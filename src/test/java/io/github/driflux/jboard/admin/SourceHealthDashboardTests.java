package io.github.driflux.jboard.admin;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.driflux.jboard.TestcontainersConfiguration;
import io.github.driflux.jboard.collector.FeedCollector;
import io.github.driflux.jboard.collector.LoopbackAllowedConfiguration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

@Import({ TestcontainersConfiguration.class, LoopbackAllowedConfiguration.class })
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class SourceHealthDashboardTests {

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	FeedCollector collector;

	AdminSession admin;

	@BeforeEach
	void setUp() throws Exception {
		jdbc.sql("DELETE FROM item_tag").update();
		jdbc.sql("DELETE FROM item").update();
		jdbc.sql("DELETE FROM source").update();
		jdbc.sql("DELETE FROM category").update();
		admin = new AdminSession(port).loggedIn();
	}

	@Test
	void sourceAnsweringNotFoundTurnsBrokenAfterTheConfiguredFailures() throws Exception {
		server.stubFor(get("/gone.rss").willReturn(aResponse().withStatus(404)));
		long id = register("사라진 블로그", "/gone.rss");
		int unstable = threshold("unstable_failures");
		int broken = threshold("broken_failures");
		assertThat(row(id).select(".health").text()).isEqualTo("정상");

		for (int failures = 1; failures <= broken; failures++) {
			makeDue(id);
			collector.collectIfDue(id);
			Element row = row(id);
			String expected = failures >= broken ? "끊김" : failures >= unstable ? "불안정" : "정상";
			assertThat(row.select(".failures").text()).isEqualTo(String.valueOf(failures));
			assertThat(row.select(".health").text()).as("after %d failures", failures).isEqualTo(expected);
		}

		Element row = row(id);
		assertThat(row.select(".health").attr("data-health")).isEqualTo("BROKEN");
		assertThat(row.select(".last-error").text()).isEqualTo("HTTP 404");
		assertThat(row.select(".last-success").text()).isEqualTo("없음");
		assertThat(admin.page("/admin/sources").select(".health-summary [data-health=BROKEN] strong").text()).isEqualTo("1");
	}

	@Test
	void sourceQuietLongerThanDormantDaysIsDormantUnlessItsOverrideAllowsMore() throws Exception {
		long id = register("릴리스 노트", "/releases.atom");
		int dormantDays = threshold("dormant_days");
		Instant lastItem = Instant.now().minus(dormantDays + 1, ChronoUnit.DAYS);
		insertItem(id, lastItem);

		Element row = row(id);
		assertThat(row.select(".health").text()).isEqualTo("휴면");
		assertThat(row.select(".last-new-item").text())
			.isEqualTo(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Seoul")).format(lastItem));

		jdbc.sql("UPDATE source SET dormant_days = ? WHERE id = ?").params(dormantDays + 10, id).update();

		assertThat(row(id).select(".health").text()).isEqualTo("정상");
	}

	@Test
	void eachSourceReadsItsOwnFailureThresholdsAndFallsBackToTheDefaults() throws Exception {
		jdbc.sql("UPDATE health_threshold SET unstable_failures = 2, broken_failures = 5").update();
		long overridden = register("덮어쓴 블로그", "/overridden.rss");
		long defaulted = register("기본값 블로그", "/defaulted.rss");
		jdbc.sql("UPDATE source SET unstable_failures = 1, broken_failures = 3 WHERE id = ?").param(overridden).update();

		failTimes(1, overridden, defaulted);
		assertThat(row(overridden).select(".health").text()).isEqualTo("불안정");
		assertThat(row(defaulted).select(".health").text()).isEqualTo("정상");

		failTimes(3, overridden, defaulted);
		assertThat(row(overridden).select(".health").text()).isEqualTo("끊김");
		assertThat(row(defaulted).select(".health").text()).isEqualTo("불안정");
	}

	@Test
	void lastNewItemIsTheLatestItemOfThatSourceOnly() throws Exception {
		long source = register("가끔 쓰는 블로그", "/sometimes.rss");
		long other = register("매일 쓰는 블로그", "/daily.rss");
		int dormantDays = threshold("dormant_days");
		Instant latest = Instant.now().minus(1, ChronoUnit.DAYS);
		insertItem(source, latest);
		insertItem(source, Instant.now().minus(dormantDays + 10, ChronoUnit.DAYS));
		insertItem(other, Instant.now());

		Element row = row(source);
		assertThat(row.select(".health").text()).isEqualTo("정상");
		assertThat(row.select(".last-new-item").text())
			.isEqualTo(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Seoul")).format(latest));
	}

	@Test
	void databaseRejectsThresholdsBelowOneButAllowsAnEmptyOverride() throws Exception {
		long id = register("블로그", "/blog.rss");

		assertThatThrownBy(() -> jdbc.sql("UPDATE health_threshold SET broken_failures = 0").update())
			.isInstanceOf(DataAccessException.class)
			.hasMessageContaining("ck_health_threshold_positive");
		assertThatThrownBy(() -> jdbc.sql("UPDATE source SET dormant_days = 0 WHERE id = ?").param(id).update())
			.isInstanceOf(DataAccessException.class)
			.hasMessageContaining("ck_source_dormant_days_positive");
		assertThat(jdbc.sql("UPDATE source SET unstable_failures = NULL WHERE id = ?").param(id).update()).isEqualTo(1);
	}

	long register(String name, String path) throws Exception {
		admin.submit("/admin/sources/new", "form.source-form",
				Map.of("name", name, "siteUrl", server.baseUrl(), "feedUrl", server.baseUrl() + path, "category", "cloud"));
		return jdbc.sql("SELECT id FROM source WHERE name = ?").param(name).query(Long.class).single();
	}

	int threshold(String column) {
		return jdbc.sql("SELECT " + column + " FROM health_threshold").query(Integer.class).single();
	}

	Element row(long id) throws Exception {
		return admin.page("/admin/sources").selectFirst("tr[data-source-id=" + id + "]");
	}

	void failTimes(int failures, long... ids) {
		for (long id : ids) {
			jdbc.sql("UPDATE source SET consecutive_failures = ? WHERE id = ?").params(failures, id).update();
		}
	}

	void makeDue(long id) {
		jdbc.sql("UPDATE source SET next_fetch_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE id = ?").param(id).update();
	}

	void insertItem(long sourceId, Instant publishedAt) {
		String link = server.baseUrl() + "/posts/" + publishedAt.toEpochMilli();
		jdbc.sql("""
				INSERT INTO item (source_id, guid, guid_hash, link, link_hash, title, published_at, collected_at)
				VALUES (?, ?, SHA2(?, 256), ?, SHA2(?, 256), '마지막 글', ?, UTC_TIMESTAMP(6))""")
			.params(sourceId, link, link, link, link, LocalDateTime.ofInstant(publishedAt, ZoneOffset.UTC))
			.update();
	}

}
