package io.github.driflux.jboard.collector;

import io.github.driflux.jboard.collector.CollectMetrics.Outcome;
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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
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

	private final CollectMetrics metrics;

	private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();

	FeedCollector(FeedFetcher fetcher, FeedParser parser, ItemStore itemStore, CollectorProperties properties, Clock clock,
			EntityManager entityManager, TransactionTemplate transactions, CollectMetrics metrics) {
		this.fetcher = fetcher;
		this.parser = parser;
		this.itemStore = itemStore;
		this.schedule = new FetchSchedule(properties.interval(), properties.maxBackoff());
		this.clock = clock;
		this.entityManager = entityManager;
		this.transactions = transactions;
		this.metrics = metrics;
	}

	public enum Run {

		DONE, DISCARDED, BUSY, SKIPPED

	}

	public Run collectIfDue(long sourceId) {
		return run(sourceId,
				source -> source.getLifecycle() == SourceLifecycle.ACTIVE && !source.getNextFetchAt().isAfter(clock.instant()));
	}

	public Run collectUnlessWaiting(long sourceId) {
		return run(sourceId,
				source -> source.getLifecycle().canCollect() && !source.isWaitingAfterFailure(clock.instant()));
	}

	public <T> Optional<T> whileNotCollecting(long sourceId, Supplier<T> action) {
		if (!inFlight.add(sourceId)) {
			return Optional.empty();
		}
		try {
			return Optional.of(action.get());
		}
		finally {
			inFlight.remove(sourceId);
		}
	}

	private Run run(long sourceId, Predicate<Source> allowed) {
		if (!inFlight.add(sourceId)) {
			return Run.BUSY;
		}
		try {
			Source source = entityManager.find(Source.class, sourceId);
			if (source == null || !allowed.test(source)) {
				return Run.SKIPPED;
			}
			long started = System.nanoTime();
			Outcome outcome = Outcome.FAILED;
			try {
				Collected collected = collect(source);
				outcome = collected.outcome();
				return collected.recorded() ? Run.DONE : Run.DISCARDED;
			}
			finally {
				metrics.record(outcome, started);
			}
		}
		finally {
			inFlight.remove(sourceId);
		}
	}

	private record Collected(Outcome outcome, boolean recorded) {
	}

	private Collected collect(Source source) {
		long sourceId = source.getId();
		String fetchedFeedUrl = source.getFeedUrl();
		URI feedUrl;
		try {
			feedUrl = URI.create(source.getFeedUrl());
		}
		catch (IllegalArgumentException e) {
			return fail(sourceId, fetchedFeedUrl, "invalid feed url", Optional.empty());
		}
		try {
			FetchResult result = fetcher.fetch(feedUrl, new ConditionalHeaders(source.getEtag(), source.getLastModified()));
			switch (result) {
				case Fetched fetched -> {
					int saved = itemStore.saveNew(source, parser.parse(fetched.body(), feedUrl), clock.instant());
					Instant now = clock.instant();
					boolean recorded = update(sourceId, fetchedFeedUrl, s -> s.recordFetched(now, fetched.validators().etag(),
							fetched.validators().lastModified(), fetched.movedPermanentlyTo(), schedule.afterSuccess(now)));
					log.info("collected source={} saved={}", sourceId, saved);
					return new Collected(Outcome.FETCHED, recorded);
				}
				case NotModified notModified -> {
					Instant now = clock.instant();
					boolean recorded = update(sourceId, fetchedFeedUrl, s -> s.recordNotModified(now, notModified.validators().etag(),
							notModified.validators().lastModified(), notModified.movedPermanentlyTo(), schedule.afterSuccess(now)));
					log.info("collected source={} notModified", sourceId);
					return new Collected(Outcome.NOT_MODIFIED, recorded);
				}
				case Failed failed -> {
					return fail(sourceId, fetchedFeedUrl, failed.reason(), failed.retryAfter());
				}
			}
		}
		catch (FeedParseException e) {
			return fail(sourceId, fetchedFeedUrl, "unparsable feed: " + e.getMessage(), Optional.empty());
		}
		catch (RuntimeException e) {
			log.error("collect error source={}", sourceId, e);
			return fail(sourceId, fetchedFeedUrl, "collect error: " + e.getClass().getSimpleName(), Optional.empty());
		}
	}

	private Collected fail(long sourceId, String fetchedFeedUrl, String reason, Optional<Duration> retryAfter) {
		return new Collected(Outcome.FAILED, update(sourceId, fetchedFeedUrl, s -> {
			Instant next = schedule.afterFailure(clock.instant(), s.getConsecutiveFailures() + 1, retryAfter);
			s.recordFailure(reason, next);
			log.warn("collect failed source={} failures={} next={} reason={}", sourceId, s.getConsecutiveFailures(), next, reason);
		}));
	}

	private boolean update(long sourceId, String fetchedFeedUrl, Consumer<Source> change) {
		return transactions.execute(status -> {
			Source current = entityManager.find(Source.class, sourceId, LockModeType.PESSIMISTIC_WRITE);
			if (current == null || !current.getFeedUrl().equals(fetchedFeedUrl)) {
				log.info("collect result dropped source={} because the source changed during collection", sourceId);
				return false;
			}
			change.accept(current);
			return true;
		});
	}

}
