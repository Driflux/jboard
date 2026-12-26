package io.github.driflux.jboard.admin;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.driflux.jboard.TestcontainersConfiguration;
import io.github.driflux.jboard.collector.CollectorScheduler;
import io.github.driflux.jboard.collector.FeedCollector;
import io.github.driflux.jboard.collector.LoopbackAllowedConfiguration;
import jakarta.persistence.EntityManager;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@Import({ TestcontainersConfiguration.class, LoopbackAllowedConfiguration.class })
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class SourceAdminTests {

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	CollectorScheduler scheduler;

	@Autowired
	FeedCollector collector;

	@Autowired
	EntityManager entityManager;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	Clock clock;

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
	void registeredSourceIsListedAsCollectingWithNewCategory() throws Exception {
		HttpResponse<String> response = register("AWS 아키텍처", "/feed.rss", "cloud");

		assertThat(response.statusCode()).isEqualTo(302);
		Document list = admin.page("/admin/sources");
		assertThat(list.select("[role=status]").text()).contains("‘AWS 아키텍처’ 출처를 등록했습니다.");
		Element row = list.selectFirst("tr[data-source-id]");
		assertThat(row.select("th a").text()).isEqualTo("AWS 아키텍처");
		assertThat(row.select(".lifecycle").text()).isEqualTo("수집 중");
		assertThat(row.select("td").get(0).text()).isEqualTo("cloud");
		assertThat(jdbc.sql("SELECT lifecycle FROM source").query(String.class).single()).isEqualTo("ACTIVE");
	}

	@Test
	void invalidInputIsShownBackWithFieldErrors() throws Exception {
		HttpResponse<String> response = admin.submit("/admin/sources/new", "form.source-form",
				Map.of("name", " ", "siteUrl", "https://example.com", "feedUrl", "file:///etc/passwd", "category", "cloud"));

		assertThat(response.statusCode()).isEqualTo(200);
		Document form = Jsoup.parse(response.body());
		assertThat(form.select("#name[aria-invalid=true][aria-describedby=name-error]")).hasSize(1);
		assertThat(form.select("#feedUrl-error").text()).contains("http 또는 https");
		assertThat(form.select("#feedUrl").val()).isEqualTo("file:///etc/passwd");
		assertThat(form.select("#siteUrl[aria-invalid]")).isEmpty();
		assertThat(jdbc.sql("SELECT COUNT(*) FROM source").query(Integer.class).single()).isZero();
	}

	@Test
	void duplicateFeedUrlIsRejected() throws Exception {
		register("첫 출처", "/feed.rss", "cloud");

		HttpResponse<String> response = register("둘째 출처", "/feed.rss", "cloud");

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(Jsoup.parse(response.body()).select("#feedUrl-error").text()).isEqualTo("이미 등록된 피드 주소입니다.");
	}

	@Test
	void collectNowStoresItemsAndReportsCount() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));
		register("AWS 아키텍처", "/feed.rss", "cloud");

		HttpResponse<String> response = act("collect");

		assertThat(response.statusCode()).isEqualTo(302);
		assertThat(admin.page("/admin/sources").select("[role=status]").text()).isEqualTo("수집했습니다. 새 글 2개.");
		assertThat(jdbc.sql("SELECT COUNT(*) FROM item").query(Integer.class).single()).isEqualTo(2);
	}

	@Test
	void collectNowReportsOnlyItemsItsOwnRunSaved() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200)
			.withHeader("ETag", "\"v1\"")
			.withBody(fixture("aws-architecture-blog.rss"))));
		server.stubFor(get("/feed.rss").atPriority(1)
			.withHeader("If-None-Match", equalTo("\"v1\""))
			.willReturn(aResponse().withStatus(304)));
		register("AWS 아키텍처", "/feed.rss", "cloud");
		long id = sourceId();
		CountDownLatch manualReachedCollector = new CountDownLatch(1);
		CountDownLatch scheduledFinished = new CountDownLatch(1);
		FeedCollector pausing = Mockito.spy(collector);
		Mockito.doAnswer(call -> {
			manualReachedCollector.countDown();
			assertThat(scheduledFinished.await(10, TimeUnit.SECONDS)).isTrue();
			return call.callRealMethod();
		}).when(pausing).collectUnlessWaiting(id);
		SourceAdmin manual = new SourceAdmin(entityManager, transactions, pausing, clock);

		CompletableFuture<SourceAdmin.CollectOutcome> collecting = CompletableFuture.supplyAsync(() -> manual.collectNow(id));
		assertThat(manualReachedCollector.await(10, TimeUnit.SECONDS)).isTrue();
		collector.collectIfDue(id);
		assertThat(jdbc.sql("SELECT COUNT(*) FROM item").query(Integer.class).single()).isEqualTo(2);
		scheduledFinished.countDown();

		assertThat(collecting.get(10, TimeUnit.SECONDS)).isEqualTo(new SourceAdmin.CollectOutcome.Collected(0));
		assertThat(server.getAllServeEvents()).extracting(event -> event.getResponse().getStatus()).containsExactlyInAnyOrder(200, 304);
	}

	@Test
	void collectNowReportsFailureReason() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(404)));
		register("사라진 블로그", "/feed.rss", "cloud");

		act("collect");

		assertThat(admin.page("/admin/sources").select("[role=status]").text()).isEqualTo("수집하지 못했습니다: HTTP 404");
	}

	@Test
	void pausedSourceIsSkippedUntilResumed() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));
		register("AWS 아키텍처", "/feed.rss", "cloud");

		act("pause");
		scheduler.collectDue();
		assertThat(server.getAllServeEvents()).isEmpty();
		assertThat(admin.page("/admin/sources").select(".lifecycle").text()).isEqualTo("일시정지");

		act("resume");
		LocalDateTime next = jdbc.sql("SELECT next_fetch_at FROM source").query(LocalDateTime.class).single();
		assertThat(next.toInstant(ZoneOffset.UTC)).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
		scheduler.collectDue();
		assertThat(server.getAllServeEvents()).hasSize(1);
	}

	@Test
	void collectNowRespectsRetryAfterAndResumeKeepsTheWait() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));
		register("AWS 아키텍처", "/feed.rss", "cloud");
		act("collect");

		act("collect");

		assertThat(admin.page("/admin/sources").select("[role=status]").text()).startsWith("실패 뒤 재시도 대기 중이라 수집하지 않았습니다.");
		assertThat(server.getAllServeEvents()).hasSize(1);
		act("pause");
		act("resume");
		LocalDateTime next = jdbc.sql("SELECT next_fetch_at FROM source").query(LocalDateTime.class).single();
		assertThat(next.toInstant(ZoneOffset.UTC)).isAfter(Instant.now().plus(55, ChronoUnit.MINUTES));
		scheduler.collectDue();
		assertThat(server.getAllServeEvents()).hasSize(1);
	}

	@Test
	void feedUrlChangedDuringCollectionDiscardsTheOldFeedsResult() throws Exception {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(200)
			.withHeader("ETag", "\"old\"")
			.withFixedDelay(2000)
			.withBody(fixture("aws-architecture-blog.rss"))));
		register("AWS 아키텍처", "/old.rss", "cloud");
		CompletableFuture<HttpResponse<String>> collecting = collectInBackground();
		awaitFirstRequest(collecting);

		HttpResponse<String> edited = admin.submit("/admin/sources/" + sourceId() + "/edit", "form.source-form",
				Map.of("name", "AWS 아키텍처", "siteUrl", server.baseUrl(), "feedUrl", server.baseUrl() + "/new.rss", "category", "cloud"));
		admin.page("/admin/sources");
		collecting.get(10, TimeUnit.SECONDS);

		assertThat(edited.statusCode()).isEqualTo(302);
		assertThat(admin.page("/admin/sources").select("[role=status]").text()).isEqualTo("수집하는 동안 피드 주소가 바뀌어 결과를 반영하지 않았습니다.");

		Map<String, Object> row = jdbc.sql("SELECT feed_url, etag, last_success_at FROM source").query().singleRow();
		assertThat(row.get("feed_url")).isEqualTo(server.baseUrl() + "/new.rss");
		assertThat(row.get("etag")).isNull();
		assertThat(row.get("last_success_at")).isNull();
	}

	@Test
	void archivingKeepsCollectedItemsVisibleAndStopsCollection() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));
		register("AWS 아키텍처", "/feed.rss", "cloud");
		act("collect");

		act("archive");
		jdbc.sql("UPDATE source SET next_fetch_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND").update();
		scheduler.collectDue();

		assertThat(server.getAllServeEvents()).hasSize(1);
		assertThat(jdbc.sql("SELECT COUNT(*) FROM item").query(Integer.class).single()).isEqualTo(2);
		assertThat(new AdminSession(port).page("/").select(".item")).hasSize(2);
		Document list = admin.page("/admin/sources");
		assertThat(list.select("caption").eachText()).containsExactly("보관한 출처");
		assertThat(list.select("tr[data-source-id] button").eachText()).containsExactly("재개");
	}

	@Test
	void invalidTransitionIsConflict() throws Exception {
		register("AWS 아키텍처", "/feed.rss", "cloud");
		act("archive");

		assertThat(admin.post("/admin/sources/" + sourceId() + "/pause", Map.of("_csrf", csrf())).statusCode()).isEqualTo(409);
		assertThat(admin.post("/admin/sources/" + sourceId() + "/collect", Map.of("_csrf", csrf())).statusCode()).isEqualTo(409);
	}

	@Test
	void changingFeedUrlForgetsValidatorsAndCollectsSoon() throws Exception {
		register("AWS 아키텍처", "/feed.rss", "cloud");
		jdbc.sql("UPDATE source SET etag = '\"v1\"', last_modified = 'Mon, 01 Dec 2026 00:00:00 GMT', next_fetch_at = '2099-01-01'").update();

		HttpResponse<String> response = admin.submit("/admin/sources/" + sourceId() + "/edit", "form.source-form",
				Map.of("name", "AWS 아키텍처", "siteUrl", server.baseUrl(), "feedUrl", server.baseUrl() + "/moved.rss", "category", "infra"));

		assertThat(response.statusCode()).isEqualTo(302);
		Map<String, Object> row = jdbc.sql("SELECT feed_url, etag, last_modified, next_fetch_at FROM source").query().singleRow();
		assertThat(row.get("feed_url")).isEqualTo(server.baseUrl() + "/moved.rss");
		assertThat(row.get("etag")).isNull();
		assertThat(row.get("last_modified")).isNull();
		assertThat(((LocalDateTime) row.get("next_fetch_at")).getYear()).isLessThan(2099);
		assertThat(admin.page("/admin/sources").selectFirst("tr[data-source-id] td").text()).isEqualTo("infra");
	}

	@Test
	void anonymousVisitorCannotManageSources() throws Exception {
		AdminSession anonymous = new AdminSession(port);

		assertThat(anonymous.get("/admin/sources").statusCode()).isEqualTo(302);
		assertThat(anonymous.post("/admin/sources", Map.of("name", "x")).statusCode()).isEqualTo(403);
	}

	@Test
	void lateFailureFromOldFeedUrlIsNotRecordedAgainstNewUrl() throws Exception {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(404).withFixedDelay(2000)));
		register("AWS 아키텍처", "/old.rss", "cloud");
		CompletableFuture<HttpResponse<String>> collecting = collectInBackground();
		awaitFirstRequest(collecting);

		admin.submit("/admin/sources/" + sourceId() + "/edit", "form.source-form",
				Map.of("name", "AWS 아키텍처", "siteUrl", server.baseUrl(), "feedUrl", server.baseUrl() + "/new.rss", "category", "cloud"));
		admin.page("/admin/sources");
		collecting.get(10, TimeUnit.SECONDS);

		assertThat(admin.page("/admin/sources").select("[role=status]").text()).isEqualTo("수집하는 동안 피드 주소가 바뀌어 결과를 반영하지 않았습니다.");
		Map<String, Object> row = jdbc.sql("SELECT consecutive_failures, last_error FROM source").query().singleRow();
		assertThat(row.get("consecutive_failures")).isEqualTo(0);
		assertThat(row.get("last_error")).isNull();
	}

	@Test
	void onlyOneCollectionPerSourceRunsAtATime() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200)
			.withFixedDelay(2000)
			.withBody(fixture("aws-architecture-blog.rss"))));
		register("AWS 아키텍처", "/feed.rss", "cloud");
		CompletableFuture<HttpResponse<String>> collecting = collectInBackground();
		awaitFirstRequest(collecting);

		assertThat(collector.collectIfDue(sourceId())).isEqualTo(new FeedCollector.Run.Busy());
		act("collect");
		assertThat(admin.page("/admin/sources").select("[role=status]").text()).startsWith("이미 이 출처를 수집하고 있습니다.");
		collecting.get(10, TimeUnit.SECONDS);

		assertThat(server.getAllServeEvents()).hasSize(1);
		assertThat(jdbc.sql("SELECT COUNT(*) FROM item").query(Integer.class).single()).isEqualTo(2);
	}

	CompletableFuture<HttpResponse<String>> collectInBackground() {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return act("collect");
			}
			catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	void awaitFirstRequest(CompletableFuture<?> collecting) throws Exception {
		Instant deadline = Instant.now().plusSeconds(10);
		while (server.getAllServeEvents().isEmpty()) {
			assertThat(collecting).as("collection ended before reaching the feed").isNotDone();
			assertThat(Instant.now()).as("feed request did not arrive").isBefore(deadline);
			Thread.sleep(50);
		}
	}

	HttpResponse<String> register(String name, String path, String category) throws Exception {
		return admin.submit("/admin/sources/new", "form.source-form",
				Map.of("name", name, "siteUrl", server.baseUrl(), "feedUrl", server.baseUrl() + path, "category", category));
	}

	HttpResponse<String> act(String action) throws Exception {
		return admin.submit("/admin/sources", "form[action$=/" + action + "]", Map.of());
	}

	long sourceId() {
		return jdbc.sql("SELECT id FROM source").query(Long.class).single();
	}

	String csrf() throws Exception {
		return admin.page("/admin/sources/new").select("input[name=_csrf]").val();
	}

	static byte[] fixture(String name) throws Exception {
		try (InputStream in = SourceAdminTests.class.getResourceAsStream("/feeds/" + name)) {
			return in.readAllBytes();
		}
	}

}
