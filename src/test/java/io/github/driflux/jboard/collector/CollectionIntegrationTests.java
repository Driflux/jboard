package io.github.driflux.jboard.collector;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.driflux.jboard.TestcontainersConfiguration;
import io.github.driflux.jboard.source.Category;
import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.source.SourceType;
import io.github.driflux.jboard.tag.Tag;
import io.github.driflux.jboard.tag.TagRule;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@Import({ TestcontainersConfiguration.class, LoopbackAllowedConfiguration.class })
@SpringBootTest
class CollectionIntegrationTests {

	static final String ETAG = "\"v1\"";

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@Autowired
	CollectorScheduler scheduler;

	@Autowired
	FeedCollector collector;

	@Autowired
	EntityManager entityManager;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	JdbcTemplate jdbc;

	Category category;

	@BeforeEach
	void setUp() {
		jdbc.update("DELETE FROM item_tag");
		jdbc.update("DELETE FROM item");
		jdbc.update("DELETE FROM tag_rule");
		jdbc.update("DELETE FROM tag");
		jdbc.update("DELETE FROM source");
		jdbc.update("DELETE FROM category");
		category = transactions.execute(status -> {
			Category created = new Category("cloud");
			entityManager.persist(created);
			return created;
		});
	}

	@Test
	void secondCollectionGetsNotModifiedAndStoresNoDuplicates() throws IOException {
		server.stubFor(get("/feed.rss").withHeader("If-None-Match", absent())
			.willReturn(aResponse().withStatus(200).withHeader("ETag", ETAG).withBody(fixture("aws-architecture-blog.rss"))));
		server.stubFor(get("/feed.rss").withHeader("If-None-Match", equalTo(ETAG))
			.willReturn(aResponse().withStatus(304).withHeader("ETag", "\"v2\"")));
		long sourceId = dueSource("/feed.rss");

		scheduler.collectDue();

		assertThat(itemCount()).isEqualTo(2);
		Source afterFirst = source(sourceId);
		assertThat(afterFirst.getEtag()).isEqualTo(ETAG);
		assertThat(afterFirst.getLastModified()).isNull();
		assertThat(afterFirst.getNextFetchAt()).isCloseTo(Instant.now().plus(30, ChronoUnit.MINUTES), within(1, ChronoUnit.MINUTES));

		makeDue(sourceId);
		scheduler.collectDue();

		server.verify(1, getRequestedFor(urlEqualTo("/feed.rss")).withHeader("If-None-Match", equalTo(ETAG)));
		assertThat(itemCount()).isEqualTo(2);
		Source afterSecond = source(sourceId);
		assertThat(afterSecond.getLastSuccessAt()).isAfterOrEqualTo(afterFirst.getLastSuccessAt());
		assertThat(afterSecond.getConsecutiveFailures()).isZero();
		assertThat(afterSecond.getEtag()).isEqualTo("\"v2\"");
		assertThat(afterSecond.getLastModified()).isNull();
	}

	@Test
	void serverIgnoringConditionalRequestStillCausesNoDuplicates() throws IOException {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));
		long sourceId = dueSource("/feed.rss");

		scheduler.collectDue();
		makeDue(sourceId);
		scheduler.collectDue();

		server.verify(2, getRequestedFor(urlEqualTo("/feed.rss")));
		assertThat(itemCount()).isEqualTo(2);
	}

	@Test
	void appliesTagRulesToTitlesIgnoringCase() throws IOException {
		transactions.executeWithoutResult(status -> {
			Tag security = new Tag("security");
			Tag mac = new Tag("mac");
			entityManager.persist(security);
			entityManager.persist(mac);
			entityManager.persist(new TagRule("ZERO OPERATOR", security));
			entityManager.persist(new TagRule("ec2 mac", mac));
		});
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));
		dueSource("/feed.rss");

		scheduler.collectDue();

		List<String> tagged = jdbc.queryForList(
				"SELECT CONCAT(i.title, ' -> ', t.name) FROM item i JOIN item_tag it ON it.item_id = i.id JOIN tag t ON t.id = it.tag_id ORDER BY t.name",
				String.class);
		assertThat(tagged).containsExactly(
				"AI coding agents on Amazon EC2 Mac: How Cognition scales Devin for macOS -> mac",
				"How Bee implemented Zero Operator Access for personal AI on AWS -> security");
	}

	@Test
	void failureRecordsErrorAndBacksOff() {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(500)));
		long sourceId = dueSource("/feed.rss");

		scheduler.collectDue();
		Source afterFirst = source(sourceId);
		makeDue(sourceId);
		scheduler.collectDue();
		Source afterSecond = source(sourceId);

		assertThat(afterFirst.getConsecutiveFailures()).isEqualTo(1);
		assertThat(afterFirst.getLastError()).isEqualTo("HTTP 500");
		assertThat(afterFirst.getNextFetchAt()).isCloseTo(Instant.now().plus(60, ChronoUnit.MINUTES), within(1, ChronoUnit.MINUTES));
		assertThat(afterSecond.getConsecutiveFailures()).isEqualTo(2);
		assertThat(afterSecond.getNextFetchAt()).isCloseTo(Instant.now().plus(120, ChronoUnit.MINUTES), within(1, ChronoUnit.MINUTES));
	}

	@Test
	void unparsableFeedIsRecordedAsFailure() {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody("<html>not a feed</html>")));
		long sourceId = dueSource("/feed.rss");

		scheduler.collectDue();

		assertThat(source(sourceId).getConsecutiveFailures()).isEqualTo(1);
		assertThat(source(sourceId).getLastError()).startsWith("unparsable feed");
	}

	@Test
	void unstorableRetryAfterIsStoredAsLatestStorableTime() {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(429).withHeader("Retry-After", "99999999999999")));
		long sourceId = dueSource("/feed.rss");

		scheduler.collectDue();

		Source after = source(sourceId);
		assertThat(after.getLastError()).isEqualTo("HTTP 429");
		assertThat(after.getNextFetchAt()).isEqualTo(FetchSchedule.LATEST_STORABLE);
	}

	@Test
	void invalidFeedUrlIsRecordedWithoutTheUrl() {
		long sourceId = transactions.execute(status -> {
			Source broken = new Source(SourceType.RSS, "broken", server.baseUrl(), "http://exa mple.com/feed?token=secret",
					entityManager.merge(category), Instant.now().minusSeconds(1));
			entityManager.persist(broken);
			return broken.getId();
		});

		scheduler.collectDue();

		assertThat(source(sourceId).getLastError()).isEqualTo("invalid feed url");
		assertThat(source(sourceId).getConsecutiveFailures()).isEqualTo(1);
	}

	@Test
	void pausedAndArchivedSourcesAreNotRequested() {
		long paused = dueSource("/paused.rss");
		long archived = dueSource("/archived.rss");
		transactions.executeWithoutResult(status -> {
			entityManager.find(Source.class, paused).pause();
			entityManager.find(Source.class, archived).archive();
		});

		scheduler.collectDue();

		server.verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void sourcesNotYetDueAreNotRequested() {
		transactions.executeWithoutResult(status -> entityManager.persist(new Source(SourceType.RSS, "later", server.baseUrl(),
				server.baseUrl() + "/later.rss", entityManager.merge(category), Instant.now().plus(10, ChronoUnit.MINUTES))));

		scheduler.collectDue();

		server.verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void scheduledCollectionRechecksLifecycleAndDueTimeRightBeforeFetching() throws IOException {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));
		long sourceId = dueSource("/feed.rss");

		jdbc.update("UPDATE source SET lifecycle = 'PAUSED' WHERE id = ?", sourceId);
		collector.collectIfDue(sourceId);
		jdbc.update("UPDATE source SET lifecycle = 'ACTIVE', next_fetch_at = UTC_TIMESTAMP(6) + INTERVAL 1 HOUR WHERE id = ?", sourceId);
		collector.collectIfDue(sourceId);

		assertThat(server.getAllServeEvents()).isEmpty();
		makeDue(sourceId);
		collector.collectIfDue(sourceId);
		assertThat(server.getAllServeEvents()).hasSize(1);
	}

	long dueSource(String path) {
		return transactions.execute(status -> {
			Source created = new Source(SourceType.RSS, "test", server.baseUrl(), server.baseUrl() + path,
					entityManager.merge(category), Instant.now().minusSeconds(1));
			entityManager.persist(created);
			return created.getId();
		});
	}

	void makeDue(long sourceId) {
		jdbc.update("UPDATE source SET next_fetch_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE id = ?", sourceId);
	}

	Source source(long sourceId) {
		return transactions.execute(status -> entityManager.find(Source.class, sourceId));
	}

	int itemCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM item", Integer.class);
	}

	static byte[] fixture(String name) throws IOException {
		try (InputStream in = CollectionIntegrationTests.class.getResourceAsStream("/feeds/" + name)) {
			return in.readAllBytes();
		}
	}

}
