package io.github.driflux.jboard.collector;

import io.github.driflux.jboard.collector.FetchResult.Failed;
import io.github.driflux.jboard.collector.FetchResult.Fetched;
import io.github.driflux.jboard.collector.FetchResult.NotModified;
import io.github.driflux.jboard.source.Source;
import jakarta.persistence.EntityManager;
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

	public void collect(long sourceId) {
		Source source = entityManager.find(Source.class, sourceId);
		if (source == null) {
			return;
		}
		URI feedUrl;
		try {
			feedUrl = URI.create(source.getFeedUrl());
		}
		catch (IllegalArgumentException e) {
			fail(source, "invalid feed url", Optional.empty());
			return;
		}
		try {
			FetchResult result = fetcher.fetch(feedUrl, new ConditionalHeaders(source.getEtag(), source.getLastModified()));
			switch (result) {
				case Fetched fetched -> {
					int saved = itemStore.saveNew(source, parser.parse(fetched.body(), feedUrl), clock.instant());
					Instant now = clock.instant();
					update(sourceId, s -> s.recordFetched(now, fetched.validators().etag(), fetched.validators().lastModified(),
							schedule.afterSuccess(now)));
					log.info("collected source={} saved={}", sourceId, saved);
				}
				case NotModified notModified -> {
					Instant now = clock.instant();
					update(sourceId, s -> s.recordNotModified(now, notModified.validators().etag(),
							notModified.validators().lastModified(), schedule.afterSuccess(now)));
					log.info("collected source={} notModified", sourceId);
				}
				case Failed failed -> fail(source, failed.reason(), failed.retryAfter());
			}
		}
		catch (FeedParseException e) {
			fail(source, "unparsable feed: " + e.getMessage(), Optional.empty());
		}
		catch (RuntimeException e) {
			fail(source, "collect error: " + e.getClass().getSimpleName(), Optional.empty());
			log.error("collect error source={}", sourceId, e);
		}
	}

	private void fail(Source source, String reason, Optional<Duration> retryAfter) {
		Instant next = schedule.afterFailure(clock.instant(), source.getConsecutiveFailures() + 1, retryAfter);
		update(source.getId(), s -> s.recordFailure(reason, next));
		log.warn("collect failed source={} failures={} next={} reason={}", source.getId(), source.getConsecutiveFailures() + 1,
				next, reason);
	}

	private void update(long sourceId, Consumer<Source> change) {
		transactions.executeWithoutResult(status -> change.accept(entityManager.find(Source.class, sourceId)));
	}

}
