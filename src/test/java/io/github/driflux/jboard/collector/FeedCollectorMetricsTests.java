package io.github.driflux.jboard.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.source.SourceType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionTemplate;

class FeedCollectorMetricsTests {

	@Test
	void collectionWhoseFailureCannotBeRecordedStillCountsAsFailed() {
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		Source source = new Source(SourceType.RSS, "블로그", "https://example.com", "https://example.com/feed", null, Instant.EPOCH);
		ReflectionTestUtils.setField(source, "id", 1L);
		EntityManager entityManager = mock(EntityManager.class);
		when(entityManager.find(Source.class, 1L)).thenReturn(source);
		FeedFetcher fetcher = mock(FeedFetcher.class);
		when(fetcher.fetch(any(), any())).thenReturn(FetchResult.Failed.of("HTTP 500"));
		TransactionTemplate transactions = mock(TransactionTemplate.class);
		when(transactions.execute(any())).thenThrow(new CannotCreateTransactionException("database is down"));
		FeedCollector collector = new FeedCollector(fetcher, mock(FeedParser.class), mock(ItemStore.class),
				new CollectorProperties(Duration.ofMinutes(30), Duration.ofHours(24)), Clock.systemUTC(), entityManager,
				transactions, new CollectMetrics(registry));

		assertThatThrownBy(() -> collector.collectIfDue(1L)).isInstanceOf(CannotCreateTransactionException.class);

		assertThat(registry.get("jboard.collect").tag("outcome", "failed").timer().count()).isEqualTo(1);
		assertThat(registry.get("jboard.collect").tag("outcome", "fetched").timer().count()).isZero();
	}

}
