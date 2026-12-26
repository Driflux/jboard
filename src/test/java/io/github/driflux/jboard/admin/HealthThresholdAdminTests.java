package io.github.driflux.jboard.admin;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.driflux.jboard.TestcontainersConfiguration;
import io.github.driflux.jboard.collector.FeedCollector;
import io.github.driflux.jboard.collector.LoopbackAllowedConfiguration;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@Import({ TestcontainersConfiguration.class, LoopbackAllowedConfiguration.class })
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class HealthThresholdAdminTests {

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	FeedCollector collector;

	AdminSession admin;

	Map<String, Object> originalDefaults;

	@BeforeEach
	void setUp() throws Exception {
		jdbc.sql("DELETE FROM item_tag").update();
		jdbc.sql("DELETE FROM item").update();
		jdbc.sql("DELETE FROM source").update();
		jdbc.sql("DELETE FROM category").update();
		originalDefaults = jdbc.sql("SELECT unstable_failures, broken_failures, dormant_days FROM health_threshold").query().singleRow();
		admin = new AdminSession(port).loggedIn();
	}

	@AfterEach
	void restoreDefaults() {
		jdbc.sql("UPDATE health_threshold SET unstable_failures = ?, broken_failures = ?, dormant_days = ?")
			.params(originalDefaults.get("unstable_failures"), originalDefaults.get("broken_failures"),
					originalDefaults.get("dormant_days"))
			.update();
	}

	@Test
	void changedDefaultsDecideTheStatusOfEverySource() throws Exception {
		server.stubFor(get("/gone.rss").willReturn(aResponse().withStatus(404)));
		long id = register("사라진 블로그", "/gone.rss");
		collector.collectIfDue(id);
		assertThat(health(id)).isEqualTo("정상");

		HttpResponse<String> response = admin.submit("/admin/health-thresholds", "form.threshold-form",
				Map.of("unstableFailures", "1", "brokenFailures", "1", "dormantDays", "30"));

		assertThat(response.statusCode()).isEqualTo(302);
		Document page = admin.page("/admin/health-thresholds");
		assertThat(page.select("[role=status]").text()).isEqualTo("전체 기본값을 저장했습니다.");
		assertThat(page.select("#brokenFailures").val()).isEqualTo("1");
		assertThat(page.select("#dormantDays").val()).isEqualTo("30");
		assertThat(health(id)).isEqualTo("끊김");
	}

	@Test
	void invalidDefaultsAreShownBackWithoutSaving() throws Exception {
		HttpResponse<String> response = admin.submit("/admin/health-thresholds", "form.threshold-form",
				Map.of("unstableFailures", "0", "brokenFailures", "", "dormantDays", "abc"));

		assertThat(response.statusCode()).isEqualTo(200);
		Document form = Jsoup.parse(response.body());
		assertThat(form.select("[role=alert]").text()).isEqualTo("입력을 확인해 주세요.");
		assertThat(form.select("#unstableFailures[aria-invalid=true][aria-describedby=unstableFailures-error]")).hasSize(1);
		assertThat(form.select("#brokenFailures-error").text()).isEqualTo("1~100 사이의 정수를 입력하세요.");
		assertThat(form.select("#dormantDays-error").text()).isEqualTo("1~3650 사이의 정수를 입력하세요.");
		assertThat(jdbc.sql("SELECT unstable_failures FROM health_threshold").query().singleValue())
			.isEqualTo(originalDefaults.get("unstable_failures"));
	}

	@Test
	void overrideAppliesOnlyToItsSourceAndBlankRestoresTheDefault() throws Exception {
		long releases = register("릴리스 노트", "/releases.atom");
		long blog = register("블로그", "/blog.rss");
		int dormantDays = ((Number) originalDefaults.get("dormant_days")).intValue();
		Instant quietSince = Instant.now().minus(dormantDays + 1, ChronoUnit.DAYS);
		insertItem(releases, quietSince);
		insertItem(blog, quietSince);

		Document form = admin.page("/admin/sources/" + releases + "/health-thresholds");
		assertThat(form.select("h1").text()).isEqualTo("‘릴리스 노트’ 상태 기준값");
		assertThat(form.select("#dormantDays").attr("placeholder")).isEqualTo(String.valueOf(dormantDays));
		assertThat(form.select("#dormantDays[required]")).isEmpty();

		admin.submit("/admin/sources/" + releases + "/health-thresholds", "form.threshold-form",
				Map.of("unstableFailures", "", "brokenFailures", "", "dormantDays", "365"));

		assertThat(admin.page("/admin/sources").select("[role=status]").text())
			.isEqualTo("‘릴리스 노트’ 출처의 상태 기준값을 저장했습니다.");
		assertThat(health(releases)).isEqualTo("정상");
		assertThat(health(blog)).isEqualTo("휴면");
		assertThat(jdbc.sql("SELECT unstable_failures, broken_failures, dormant_days FROM source WHERE id = ?")
			.param(releases)
			.query()
			.singleRow()).containsEntry("unstable_failures", null).containsEntry("broken_failures", null).containsEntry("dormant_days", 365);

		admin.submit("/admin/sources/" + releases + "/health-thresholds", "form.threshold-form",
				Map.of("unstableFailures", "", "brokenFailures", "", "dormantDays", ""));

		assertThat(health(releases)).isEqualTo("휴면");
		assertThat(jdbc.sql("SELECT dormant_days FROM source WHERE id = ?").param(releases).query().singleRow())
			.containsEntry("dormant_days", null);
	}

	@Test
	void invalidOverrideNextToABlankOneKeepsEveryStoredOverride() throws Exception {
		long id = register("릴리스 노트", "/releases.atom");
		jdbc.sql("UPDATE source SET unstable_failures = 3, broken_failures = 8, dormant_days = 365 WHERE id = ?").param(id).update();

		HttpResponse<String> response = admin.submit("/admin/sources/" + id + "/health-thresholds", "form.threshold-form",
				Map.of("unstableFailures", "", "brokenFailures", "8", "dormantDays", "3651"));

		assertThat(response.statusCode()).isEqualTo(200);
		Document form = Jsoup.parse(response.body());
		assertThat(form.select("#dormantDays[aria-invalid=true][aria-describedby=dormantDays-error]")).hasSize(1);
		assertThat(form.select("#dormantDays-error").text()).isEqualTo("1~3650 사이의 정수를 입력하세요.");
		assertThat(form.select("#unstableFailures[aria-invalid]")).isEmpty();
		assertThat(form.select("#unstableFailures").val()).isEmpty();
		assertThat(jdbc.sql("SELECT unstable_failures, broken_failures, dormant_days FROM source WHERE id = ?").param(id).query().singleRow())
			.containsEntry("unstable_failures", 3)
			.containsEntry("broken_failures", 8)
			.containsEntry("dormant_days", 365);
	}

	@Test
	void savedThresholdsKeepEachValueInItsOwnField() throws Exception {
		long id = register("릴리스 노트", "/releases.atom");

		admin.submit("/admin/health-thresholds", "form.threshold-form",
				Map.of("unstableFailures", "3", "brokenFailures", "8", "dormantDays", "30"));
		admin.submit("/admin/sources/" + id + "/health-thresholds", "form.threshold-form",
				Map.of("unstableFailures", "4", "brokenFailures", "9", "dormantDays", "365"));

		assertThat(jdbc.sql("SELECT unstable_failures, broken_failures, dormant_days FROM health_threshold").query().singleRow())
			.containsEntry("unstable_failures", 3)
			.containsEntry("broken_failures", 8)
			.containsEntry("dormant_days", 30);
		assertThat(jdbc.sql("SELECT unstable_failures, broken_failures, dormant_days FROM source WHERE id = ?").param(id).query().singleRow())
			.containsEntry("unstable_failures", 4)
			.containsEntry("broken_failures", 9)
			.containsEntry("dormant_days", 365);
		Document defaults = admin.page("/admin/health-thresholds");
		assertThat(defaults.select("#unstableFailures").val()).isEqualTo("3");
		assertThat(defaults.select("#brokenFailures").val()).isEqualTo("8");
		assertThat(defaults.select("#dormantDays").val()).isEqualTo("30");
		Document overrides = admin.page("/admin/sources/" + id + "/health-thresholds");
		assertThat(overrides.select("#unstableFailures").val()).isEqualTo("4");
		assertThat(overrides.select("#brokenFailures").val()).isEqualTo("9");
		assertThat(overrides.select("#dormantDays").val()).isEqualTo("365");
	}

	@Test
	void unknownSourceIsNotFoundAndAnonymousVisitorIsSentToLogin() throws Exception {
		assertThat(admin.get("/admin/sources/999999/health-thresholds").statusCode()).isEqualTo(404);

		HttpResponse<String> anonymous = new AdminSession(port).get("/admin/health-thresholds");
		assertThat(anonymous.statusCode()).isEqualTo(302);
		assertThat(anonymous.headers().firstValue("Location")).hasValueSatisfying(location -> assertThat(location).endsWith("/admin/login"));
	}

	long register(String name, String path) throws Exception {
		admin.submit("/admin/sources/new", "form.source-form",
				Map.of("name", name, "siteUrl", server.baseUrl(), "feedUrl", server.baseUrl() + path, "category", "cloud"));
		admin.page("/admin/sources");
		return jdbc.sql("SELECT id FROM source WHERE name = ?").param(name).query(Long.class).single();
	}

	String health(long id) throws Exception {
		return admin.page("/admin/sources").selectFirst("tr[data-source-id=" + id + "] .health").text();
	}

	void insertItem(long sourceId, Instant publishedAt) {
		String link = server.baseUrl() + "/posts/" + sourceId;
		jdbc.sql("""
				INSERT INTO item (source_id, guid, guid_hash, link, link_hash, title, published_at, collected_at)
				VALUES (?, ?, SHA2(?, 256), ?, SHA2(?, 256), '마지막 글', ?, UTC_TIMESTAMP(6))""")
			.params(sourceId, link, link, link, link, LocalDateTime.ofInstant(publishedAt, ZoneOffset.UTC))
			.update();
	}

}
