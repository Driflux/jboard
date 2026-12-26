package io.github.driflux.jboard.admin;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.extension.ResponseDefinitionTransformerV2;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import io.github.driflux.jboard.TestcontainersConfiguration;
import io.github.driflux.jboard.collector.FeedCollector;
import io.github.driflux.jboard.collector.LoopbackAllowedConfiguration;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jsoup.nodes.Element;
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
class SourceMoveAdminTests {

	static final HeldResponse heldResponse = new HeldResponse();

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance()
		.options(wireMockConfig().dynamicPort().extensions(heldResponse))
		.build();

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
		jdbc.sql("DELETE FROM tag_rule").update();
		jdbc.sql("DELETE FROM tag").update();
		jdbc.sql("DELETE FROM source").update();
		jdbc.sql("DELETE FROM category").update();
		admin = new AdminSession(port).loggedIn();
	}

	@Test
	void permanentRedirectIsSuggestedAndAppliedOnlyAfterApproval() throws Exception {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(200).withHeader("ETag", "\"v1\"").withBody(fixture())));
		long id = register("이사한 블로그", "/old.rss");

		collector.collectIfDue(id);

		Element row = row(id);
		assertThat(row.select(".health").text()).isEqualTo("주소 이전");
		assertThat(row.select(".moved-to").text()).isEqualTo("새 주소로 영구 이동: " + server.baseUrl() + "/new.rss");
		assertThat(feedUrl(id)).isEqualTo(server.baseUrl() + "/old.rss");

		HttpResponse<String> response = admin.submit("/admin/sources", "form[action$=/accept-move]", Map.of());

		assertThat(response.statusCode()).isEqualTo(302);
		assertThat(admin.page("/admin/sources").select("[role=status]").text()).isEqualTo("피드 주소를 새 주소로 바꿨습니다.");
		assertThat(feedUrl(id)).isEqualTo(server.baseUrl() + "/new.rss");
		assertThat(jdbc.sql("SELECT etag FROM source WHERE id = ?").param(id).query().singleRow()).containsEntry("etag", null);
		Element moved = row(id);
		assertThat(moved.select(".health").text()).isEqualTo("정상");
		assertThat(moved.select(".moved-to")).isEmpty();
		assertThat(moved.select("form[action$=/accept-move]")).isEmpty();

		collector.collectIfDue(id);

		server.verify(1, getRequestedFor(urlEqualTo("/old.rss")));
		server.verify(2, getRequestedFor(urlEqualTo("/new.rss")));
		assertThat(row(id).select(".health").text()).isEqualTo("정상");
	}

	@Test
	void suggestionDisappearsWhenTheOldAddressAnswersDirectlyAgain() throws Exception {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(200).withBody(fixture())));
		long id = register("이사한 블로그", "/old.rss");
		collector.collectIfDue(id);
		assertThat(row(id).select(".health").text()).isEqualTo("주소 이전");

		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(200).withBody(fixture())));
		makeDue(id);
		collector.collectIfDue(id);

		assertThat(row(id).select(".health").text()).isEqualTo("정상");
		assertThat(row(id).select(".moved-to")).isEmpty();
	}

	@Test
	void approvalOfAStaleSuggestionIsConflictAndChangesNothing() throws Exception {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(200).withBody(fixture())));
		long id = register("이사한 블로그", "/old.rss");
		collector.collectIfDue(id);

		HttpResponse<String> response = admin.submit("/admin/sources", "form[action$=/accept-move]",
				Map.of("feedUrl", server.baseUrl() + "/elsewhere.rss"));

		assertThat(response.statusCode()).isEqualTo(409);
		assertThat(feedUrl(id)).isEqualTo(server.baseUrl() + "/old.rss");
	}

	@Test
	void suggestionWithdrawnAfterThePageWasShownIsConflict() throws Exception {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(200).withBody(fixture())));
		long id = register("이사한 블로그", "/old.rss");
		collector.collectIfDue(id);
		Element form = row(id).selectFirst("form[action$=/accept-move]");
		Map<String, String> fields = new LinkedHashMap<>();
		form.select("input[type=hidden]").forEach(input -> fields.put(input.attr("name"), input.val()));

		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(200).withBody(fixture())));
		makeDue(id);
		collector.collectIfDue(id);
		HttpResponse<String> response = admin.post(form.attr("action"), fields);

		assertThat(fields).containsEntry("feedUrl", server.baseUrl() + "/new.rss");
		assertThat(response.statusCode()).isEqualTo(409);
		assertThat(feedUrl(id)).isEqualTo(server.baseUrl() + "/old.rss");
	}

	@Test
	void approvalWhileTheNewAddressAskedToWaitKeepsTheWait() throws Exception {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(200).withBody(fixture())));
		long id = register("이사한 블로그", "/old.rss");
		collector.collectIfDue(id);
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(429).withHeader("Retry-After", "7200")));
		makeDue(id);
		collector.collectIfDue(id);
		Instant waitUntil = nextFetchAt(id);
		assertThat(waitUntil).isAfter(Instant.now().plus(110, ChronoUnit.MINUTES));
		assertThat(row(id).select(".health").text()).isEqualTo("주소 이전");

		admin.submit("/admin/sources", "form[action$=/accept-move]", Map.of());

		assertThat(feedUrl(id)).isEqualTo(server.baseUrl() + "/new.rss");
		assertThat(nextFetchAt(id)).isEqualTo(waitUntil);
		collector.collectIfDue(id);
		server.verify(2, getRequestedFor(urlEqualTo("/new.rss")));
	}

	@Test
	void approvalIsRefusedWhileTheSourceIsBeingCollected() throws Exception {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(200).withBody(fixture())));
		long id = register("이사한 블로그", "/old.rss");
		collector.collectIfDue(id);
		server.stubFor(get("/new.rss").willReturn(
				aResponse().withStatus(429).withHeader("Retry-After", "7200").withTransformers(heldResponse.getName())));
		makeDue(id);
		CompletableFuture<FeedCollector.Run> collecting = CompletableFuture.supplyAsync(() -> collector.collectIfDue(id));
		try {
			assertThat(heldResponse.arrived.await(5, TimeUnit.SECONDS)).as("collection reached the new address").isTrue();
			admin.submit("/admin/sources", "form[action$=/accept-move]", Map.of());
		}
		finally {
			heldResponse.released.countDown();
		}

		assertThat(admin.page("/admin/sources").select("[role=status]").text())
			.isEqualTo("새 주소로 바꾸지 못했습니다: 지금 이 출처를 수집하고 있습니다. 잠시 뒤 다시 시도해 주세요.");
		assertThat(feedUrl(id)).isEqualTo(server.baseUrl() + "/old.rss");
		assertThat(collecting.get(10, TimeUnit.SECONDS)).isInstanceOf(FeedCollector.Run.Failed.class);
		Instant waitUntil = nextFetchAt(id);
		assertThat(waitUntil).isAfter(Instant.now().plus(110, ChronoUnit.MINUTES));

		admin.submit("/admin/sources", "form[action$=/accept-move]", Map.of());
		collector.collectIfDue(id);

		assertThat(feedUrl(id)).isEqualTo(server.baseUrl() + "/new.rss");
		assertThat(nextFetchAt(id)).isEqualTo(waitUntil);
		server.verify(2, getRequestedFor(urlEqualTo("/new.rss")));
	}

	@Test
	void approvalIsRefusedWhenAnotherSourceAlreadyUsesTheNewAddress() throws Exception {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(200).withBody(fixture())));
		long id = register("이사한 블로그", "/old.rss");
		register("이미 있는 출처", "/new.rss");
		collector.collectIfDue(id);

		admin.submit("/admin/sources", "tr[data-source-id=" + id + "] form[action$=/accept-move]", Map.of());

		assertThat(admin.page("/admin/sources").select("[role=status]").text())
			.isEqualTo("새 주소로 바꾸지 못했습니다: 이미 등록된 피드 주소입니다.");
		assertThat(feedUrl(id)).isEqualTo(server.baseUrl() + "/old.rss");
		assertThat(row(id).select(".health").text()).isEqualTo("주소 이전");
	}

	long register(String name, String path) throws Exception {
		admin.submit("/admin/sources/new", "form.source-form",
				Map.of("name", name, "siteUrl", server.baseUrl(), "feedUrl", server.baseUrl() + path, "category", "cloud"));
		admin.page("/admin/sources");
		return jdbc.sql("SELECT id FROM source WHERE name = ?").param(name).query(Long.class).single();
	}

	Element row(long id) throws Exception {
		return admin.page("/admin/sources").selectFirst("tr[data-source-id=" + id + "]");
	}

	String feedUrl(long id) {
		return jdbc.sql("SELECT feed_url FROM source WHERE id = ?").param(id).query(String.class).single();
	}

	Instant nextFetchAt(long id) {
		return jdbc.sql("SELECT next_fetch_at FROM source WHERE id = ?")
			.param(id)
			.query(LocalDateTime.class)
			.single()
			.toInstant(ZoneOffset.UTC);
	}

	void makeDue(long id) {
		jdbc.sql("UPDATE source SET next_fetch_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE id = ?").param(id).update();
	}

	static final class HeldResponse implements ResponseDefinitionTransformerV2 {

		final CountDownLatch arrived = new CountDownLatch(1);

		final CountDownLatch released = new CountDownLatch(1);

		@Override
		public ResponseDefinition transform(ServeEvent serveEvent) {
			arrived.countDown();
			try {
				released.await(10, TimeUnit.SECONDS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			return serveEvent.getResponseDefinition();
		}

		@Override
		public String getName() {
			return "held-response";
		}

		@Override
		public boolean applyGlobally() {
			return false;
		}

	}

	static byte[] fixture() throws Exception {
		try (InputStream in = SourceMoveAdminTests.class.getResourceAsStream("/feeds/aws-architecture-blog.rss")) {
			return in.readAllBytes();
		}
	}

}
