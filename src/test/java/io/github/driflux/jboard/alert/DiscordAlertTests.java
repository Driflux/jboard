package io.github.driflux.jboard.alert;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.driflux.jboard.TestcontainersConfiguration;
import io.github.driflux.jboard.collector.FeedCollector;
import io.github.driflux.jboard.collector.LoopbackAllowedConfiguration;
import io.github.driflux.jboard.source.Category;
import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.source.SourceType;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Import({ TestcontainersConfiguration.class, LoopbackAllowedConfiguration.class })
@SpringBootTest
class DiscordAlertTests {

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@DynamicPropertySource
	static void discordWebhook(DynamicPropertyRegistry registry) {
		registry.add("jboard.alert.discord-webhook-url", () -> server.baseUrl() + "/webhook");
	}

	@Autowired
	SourceAlerts sourceAlerts;

	@Autowired
	NewItemsAlert newItemsAlert;

	@Autowired
	FeedCollector collector;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	EntityManager entityManager;

	@Autowired
	TransactionTemplate transactions;

	@BeforeEach
	void setUp() {
		jdbc.sql("DELETE FROM alert_state").update();
		jdbc.sql("DELETE FROM item_tag").update();
		jdbc.sql("DELETE FROM item").update();
		jdbc.sql("DELETE FROM tag_rule").update();
		jdbc.sql("DELETE FROM tag").update();
		jdbc.sql("DELETE FROM source").update();
		jdbc.sql("DELETE FROM category").update();
		server.stubFor(post("/webhook").willReturn(aResponse().withStatus(204)));
	}

	@Test
	void deliberatelyFailingSourceIsReportedToDiscordOnceWhenItBreaks() {
		server.stubFor(get("/gone.rss").willReturn(aResponse().withStatus(404)));
		long id = source("사라진 블로그", "/gone.rss");
		sourceAlerts.check();
		int broken = threshold("broken_failures");

		for (int failure = 1; failure <= broken; failure++) {
			makeDue(id);
			collector.collectIfDue(id);
			sourceAlerts.check();
		}
		sourceAlerts.check();

		List<JsonNode> sent = webhookBodies();
		assertThat(sent).hasSize(1);
		assertThat(sent.getFirst().get("content").asString())
			.isEqualTo("[jboard] 출처 끊김\n- 사라진 블로그: 연속 실패 " + broken + "회, 최근 오류 HTTP 404");
		assertThat(sent.getFirst().get("allowed_mentions").get("parse")).isEmpty();
		server.verify(postRequestedFor(urlEqualTo("/webhook")).withHeader("Content-Type", equalTo("application/json")));
	}

	@Test
	void unstableAndDormantSourcesWaitForOneDailyDigest() {
		long unstable = source("흔들리는 블로그", "/unstable.rss");
		long dormant = source("쉬는 블로그", "/dormant.rss");
		jdbc.sql("UPDATE source SET consecutive_failures = ?, last_error = 'HTTP 503' WHERE id = ?")
			.params(threshold("unstable_failures"), unstable)
			.update();
		insertItem(dormant, Instant.parse("2026-01-02T20:00:00Z"));

		sourceAlerts.check();
		assertThat(webhookBodies()).isEmpty();

		sourceAlerts.digest();
		sourceAlerts.digest();

		List<JsonNode> sent = webhookBodies();
		assertThat(sent).hasSize(1);
		assertThat(sent.getFirst().get("content").asString()).isEqualTo("""
				[jboard] 출처 상태 하루 요약: 불안정 1곳, 휴면 1곳
				- [불안정] 흔들리는 블로그: 연속 실패 %d회, 최근 오류 HTTP 503
				- [휴면] 쉬는 블로그: 마지막 새 글 2026-01-03""".formatted(threshold("unstable_failures")));
	}

	@Test
	void sourceThatChangesStateBeforeTheDigestIsSummarizedOnceInItsCurrentState() {
		long id = source("흔들리는 블로그", "/unstable.rss");
		jdbc.sql("UPDATE source SET consecutive_failures = ?, last_error = 'HTTP 503' WHERE id = ?")
			.params(threshold("unstable_failures"), id)
			.update();
		sourceAlerts.check();
		jdbc.sql("UPDATE source SET consecutive_failures = 0 WHERE id = ?").param(id).update();
		insertItem(id, Instant.parse("2025-06-01T00:00:00Z"));

		sourceAlerts.digest();
		sourceAlerts.check();
		sourceAlerts.digest();

		List<JsonNode> sent = webhookBodies();
		assertThat(sent).hasSize(1);
		assertThat(sent.getFirst().get("content").asString())
			.isEqualTo("[jboard] 출처 상태 하루 요약: 휴면 1곳\n- [휴면] 흔들리는 블로그: 마지막 새 글 2025-06-01");
	}

	@Test
	void sourcesAlreadyReportedAreNotRepeatedWhenALaterMessageFails() {
		server.stubFor(post("/webhook").inScenario("discord").whenScenarioStateIs(Scenario.STARTED)
			.willReturn(aResponse().withStatus(204))
			.willSetStateTo("failing"));
		server.stubFor(post("/webhook").inScenario("discord").whenScenarioStateIs("failing")
			.willReturn(aResponse().withStatus(429))
			.willSetStateTo("recovered"));
		server.stubFor(post("/webhook").inScenario("discord").whenScenarioStateIs("recovered")
			.willReturn(aResponse().withStatus(204)));
		List<String> names = List.of("블로그 하나", "블로그 둘", "블로그 셋");
		for (String name : names) {
			long id = source(name, "/gone-" + names.indexOf(name) + ".rss");
			jdbc.sql("UPDATE source SET consecutive_failures = ?, last_error = ? WHERE id = ?")
				.params(threshold("broken_failures"), "오류 ".repeat(300), id)
				.update();
		}

		sourceAlerts.check();
		sourceAlerts.check();
		sourceAlerts.check();

		List<String> contents = webhookBodies().stream().map(body -> body.get("content").asString()).toList();
		assertThat(contents).hasSize(3);
		List<String> first = names.stream().filter(contents.get(0)::contains).toList();
		List<String> retried = names.stream().filter(contents.get(2)::contains).toList();
		assertThat(first).hasSize(2);
		assertThat(contents.get(1)).isEqualTo(contents.get(2));
		assertThat(retried).singleElement().isNotIn(first);
	}

	@Test
	void sourceThatRecoversBeforeTheDigestIsLeftOut() {
		long id = source("흔들리는 블로그", "/unstable.rss");
		jdbc.sql("UPDATE source SET consecutive_failures = ? WHERE id = ?").params(threshold("unstable_failures"), id).update();
		sourceAlerts.check();
		jdbc.sql("UPDATE source SET consecutive_failures = 0 WHERE id = ?").param(id).update();
		sourceAlerts.check();

		sourceAlerts.digest();

		assertThat(webhookBodies()).isEmpty();
	}

	@Test
	void failedDeliveryIsRetriedOnTheNextCheck() {
		server.stubFor(post("/webhook").inScenario("discord").whenScenarioStateIs(Scenario.STARTED)
			.willReturn(aResponse().withStatus(500))
			.willSetStateTo("recovered"));
		server.stubFor(post("/webhook").inScenario("discord").whenScenarioStateIs("recovered")
			.willReturn(aResponse().withStatus(204)));
		long id = source("사라진 블로그", "/gone.rss");
		jdbc.sql("UPDATE source SET consecutive_failures = ?, last_error = 'HTTP 404' WHERE id = ?")
			.params(threshold("broken_failures"), id)
			.update();

		sourceAlerts.check();
		sourceAlerts.check();
		sourceAlerts.check();

		assertThat(webhookBodies()).hasSize(2);
		assertThat(jdbc.sql("SELECT state FROM alert_state WHERE subject = ?").param("source:" + id).query(String.class).single())
			.isEqualTo("BROKEN");
	}

	@Test
	void hourWithoutNewItemsIsReportedOnceWhileItLasts() {
		long id = source("블로그", "/feed.rss");

		newItemsAlert.check();
		newItemsAlert.check();
		insertItem(id, Instant.now());
		newItemsAlert.check();
		jdbc.sql("UPDATE item SET collected_at = UTC_TIMESTAMP(6) - INTERVAL 2 HOUR").update();
		newItemsAlert.check();

		List<JsonNode> sent = webhookBodies();
		assertThat(sent).hasSize(2);
		assertThat(sent).allSatisfy(body -> assertThat(body.get("content").asString())
			.isEqualTo("[jboard] 최근 1시간 동안 새 글이 0건입니다. 수집이 멈췄는지 확인하세요."));
	}

	@Test
	void noCollectingSourceMeansNoQuietAlert() {
		long id = source("멈춘 블로그", "/feed.rss");
		jdbc.sql("UPDATE source SET lifecycle = 'PAUSED' WHERE id = ?").param(id).update();

		newItemsAlert.check();

		assertThat(webhookBodies()).isEmpty();
	}

	List<JsonNode> webhookBodies() {
		JsonMapper json = JsonMapper.builder().build();
		return server.findAll(postRequestedFor(urlEqualTo("/webhook")))
			.stream()
			.map(request -> json.readTree(request.getBodyAsString()))
			.toList();
	}

	long source(String name, String path) {
		return transactions.execute(status -> {
			Category category = entityManager.createQuery("SELECT c FROM Category c", Category.class)
				.getResultStream()
				.findFirst()
				.orElseGet(() -> {
					Category created = new Category("cloud");
					entityManager.persist(created);
					return created;
				});
			Source source = new Source(SourceType.RSS, name, server.baseUrl(), server.baseUrl() + path, category,
					Instant.now().minusSeconds(1));
			entityManager.persist(source);
			return source.getId();
		});
	}

	int threshold(String column) {
		return jdbc.sql("SELECT " + column + " FROM health_threshold").query(Integer.class).single();
	}

	void makeDue(long id) {
		jdbc.sql("UPDATE source SET next_fetch_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE id = ?").param(id).update();
	}

	void insertItem(long sourceId, Instant publishedAt) {
		String link = server.baseUrl() + "/posts/" + sourceId + "-" + publishedAt.toEpochMilli();
		jdbc.sql("""
				INSERT INTO item (source_id, guid, guid_hash, link, link_hash, title, published_at, collected_at)
				VALUES (?, ?, SHA2(?, 256), ?, SHA2(?, 256), '글', ?, UTC_TIMESTAMP(6))""")
			.params(sourceId, link, link, link, link, LocalDateTime.ofInstant(publishedAt, ZoneOffset.UTC))
			.update();
	}

}
