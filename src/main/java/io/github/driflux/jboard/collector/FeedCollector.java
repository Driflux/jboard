package io.github.driflux.jboard.collector;

import io.github.driflux.jboard.collector.FetchResult.Failed;
import io.github.driflux.jboard.collector.FetchResult.Fetched;
import io.github.driflux.jboard.collector.FetchResult.NotModified;
import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.source.SourceLifecycle;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class FeedCollector {

	private static final Logger log = LoggerFactory.getLogger(FeedCollector.class);

	private final FeedFetcher fetcher;

	private final FeedParser parser;

	private final ItemStore itemStore;

	private final FetchSchedule schedule;

	private final Clock clock;

	private final EntityManager entityManager;

	private final TransactionTemplate transactions;

	FeedCollector(FeedFetcher fetcher, FeedParser parser, ItemStore itemStore, CollectorProperties properties, Clock clock,
			EntityManager entityManager, TransactionTemplate transactions) {
		this.fetcher = fetcher;
		this.parser = parser;
		this.itemStore = itemStore;
		this.schedule = new FetchSchedule(properties.interval(), properties.maxBackoff());
		this.clock = clock;
		this.entityManager = entityManager;
		this.transactions = transactions;
	}

	public void collectIfDue(long sourceId) {
		Source source = entityManager.find(Source.class, sourceId);
		if (source != null && source.getLifecycle() == SourceLifecycle.ACTIVE && !source.getNextFetchAt().isAfter(clock.instant())) {
			collect(source);
		}
	}

	public void collect(long sourceId) {
		Source source = entityManager.find(Source.class, sourceId);
		if (source != null) {
			collect(source);
		}
	}

	private void collect(Source source) {
		long sourceId = source.getId();
		String fetchedFeedUrl = source.getFeedUrl();
		URI feedUrl;
		try {
			feedUrl = URI.create(source.getFeedUrl());
		}
		catch (IllegalArgumentException e) {
			fail(sourceId, fetchedFeedUrl, "invalid feed url", Optional.empty());
			return;
		}
		try {
			FetchResult result = fetcher.fetch(feedUrl, new ConditionalHeaders(source.getEtag(), source.getLastModified()));
			switch (result) {
				case Fetched fetched -> {
					int saved = itemStore.saveNew(source, parser.parse(fetched.body(), feedUrl), clock.instant());
					Instant now = clock.instant();
					update(sourceId, fetchedFeedUrl, s -> s.recordFetched(now, fetched.validators().etag(), fetched.validators().lastModified(),
							schedule.afterSuccess(now)));
					log.info("collected source={} saved={}", sourceId, saved);
				}
				case NotModified notModified -> {
					Instant now = clock.instant();
					update(sourceId, fetchedFeedUrl, s -> s.recordNotModified(now, notModified.validators().etag(),
							notModified.validators().lastModified(), schedule.afterSuccess(now)));
					log.info("collected source={} notModified", sourceId);
				}
				case Failed failed -> fail(sourceId, fetchedFeedUrl, failed.reason(), failed.retryAfter());
			}
		}
		catch (FeedParseException e) {
			fail(sourceId, fetchedFeedUrl, "unparsable feed: " + e.getMessage(), Optional.empty());
		}
		catch (RuntimeException e) {
			fail(sourceId, fetchedFeedUrl, "collect error: " + e.getClass().getSimpleName(), Optional.empty());
			log.error("collect error source={}", sourceId, e);
		}
	}

	private void fail(long sourceId, String fetchedFeedUrl, String reason, Optional<Duration> retryAfter) {
		update(sourceId, fetchedFeedUrl, s -> {
			Instant next = schedule.afterFailure(clock.instant(), s.getConsecutiveFailures() + 1, retryAfter);
			s.recordFailure(reason, next);
			log.warn("collect failed source={} failures={} next={} reason={}", sourceId, s.getConsecutiveFailures(), next, reason);
		});
	}

	private void update(long sourceId, String fetchedFeedUrl, Consumer<Source> change) {
		transactions.executeWithoutResult(status -> {
			Source current = entityManager.find(Source.class, sourceId, LockModeType.PESSIMISTIC_WRITE);
			if (current == null || !current.getFeedUrl().equals(fetchedFeedUrl)) {
				log.info("collect result dropped source={} because the source changed during collection", sourceId);
				return;
			}
			change.accept(current);
		});
	}

}
