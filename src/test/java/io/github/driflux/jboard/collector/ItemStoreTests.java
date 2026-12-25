package io.github.driflux.jboard.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.querydsl.jpa.impl.JPAQueryFactory;
import io.github.driflux.jboard.TestcontainersConfiguration;
import io.github.driflux.jboard.item.Item;
import io.github.driflux.jboard.source.Category;
import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.source.SourceType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ItemStoreTests {

	static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");

	@Autowired
	ItemStore store;

	@Autowired
	EntityManager entityManager;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	JPAQueryFactory queryFactory;

	@Autowired
	PlatformTransactionManager transactionManager;

	Source source;

	Source other;

	@BeforeEach
	void setUp() {
		jdbc.update("DELETE FROM item_tag");
		jdbc.update("DELETE FROM item");
		jdbc.update("DELETE FROM source");
		jdbc.update("DELETE FROM category");
		transactions.executeWithoutResult(status -> {
			Category category = new Category("backend");
			entityManager.persist(category);
			source = new Source(SourceType.RSS, "A", "https://a.example.com", "https://a.example.com/feed", category, NOW);
			other = new Source(SourceType.RSS, "B", "https://b.example.com", "https://b.example.com/feed", category, NOW);
			entityManager.persist(source);
			entityManager.persist(other);
		});
	}

	@Test
	void everyCommittedItemIsCountedEvenWhenALaterItemFails() {
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		EntityManager failingOnSecond = mock(EntityManager.class, AdditionalAnswers.delegatesTo(entityManager));
		doThrow(new PersistenceException("disk full")).when(failingOnSecond)
			.persist(argThat(candidate -> candidate instanceof Item item && item.getTitle().equals("title urn:2")));
		ItemStore failing = new ItemStore(failingOnSecond, queryFactory, transactionManager, new CollectMetrics(registry));

		assertThatThrownBy(() -> failing.saveNew(source, entries(1, 3), NOW)).isInstanceOf(PersistenceException.class);

		assertThat(itemCount()).isEqualTo(1);
		assertThat(registry.get("jboard.items.new").counter().count()).isEqualTo(1);
	}

	@Test
	void savesOnlyEntriesNotSeenBefore() {
		assertThat(store.saveNew(source, entries(1, 3), NOW)).isEqualTo(3);

		assertThat(store.saveNew(source, entries(1, 5), NOW)).isEqualTo(2);
		assertThat(store.saveNew(source, entries(1, 5), NOW)).isZero();
		assertThat(itemCount()).isEqualTo(5);
	}

	@Test
	void skipsLinkAlreadyCollectedFromAnotherSource() {
		store.saveNew(other, List.of(entry("b-1", "https://example.com/shared")), NOW);

		int saved = store.saveNew(source, List.of(entry("a-1", "https://example.com/shared"), entry("a-2", "https://example.com/own")), NOW);

		assertThat(saved).isEqualTo(1);
		assertThat(itemCount()).isEqualTo(2);
	}

	@Test
	void savesDuplicatesWithinOneFeedOnce() {
		int saved = store.saveNew(source, List.of(entry("1", "https://example.com/1"), entry("1", "https://example.com/1-again"),
				entry("2", "https://example.com/1")), NOW);

		assertThat(saved).isEqualTo(1);
		assertThat(itemCount()).isEqualTo(1);
	}

	@Test
	void entryBlockedByStoredLinkDoesNotHideLaterEntryWithSameGuid() {
		store.saveNew(other, List.of(entry("b-1", "https://example.com/A")), NOW);

		int saved = store.saveNew(source, List.of(entry("1", "https://example.com/A"), entry("1", "https://example.com/B")), NOW);

		assertThat(saved).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT link FROM item WHERE source_id = ?", String.class, source.getId()))
			.isEqualTo("https://example.com/B");
	}

	@Test
	void savedEntriesSurviveRollbackOfCallerTransaction() {
		transactions.executeWithoutResult(status -> {
			store.saveNew(source, entries(1, 2), NOW);
			status.setRollbackOnly();
		});

		assertThat(itemCount()).isEqualTo(2);
	}

	@Test
	void concurrentSavesOfSameFeedStoreEachEntryOnce() throws Exception {
		List<ParsedEntry> feed = entries(1, 20);
		int workers = 4;
		CountDownLatch start = new CountDownLatch(1);
		List<Callable<Integer>> tasks = new ArrayList<>();
		for (int i = 0; i < workers; i++) {
			tasks.add(() -> {
				start.await();
				return store.saveNew(source, feed, NOW);
			});
		}
		int total = 0;
		try (ExecutorService pool = Executors.newFixedThreadPool(workers)) {
			List<Future<Integer>> results = tasks.stream().map(pool::submit).toList();
			start.countDown();
			for (Future<Integer> result : results) {
				total += result.get();
			}
		}

		assertThat(total).isEqualTo(20);
		assertThat(itemCount()).isEqualTo(20);
	}

	int itemCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM item", Integer.class);
	}

	static List<ParsedEntry> entries(int from, int to) {
		return IntStream.rangeClosed(from, to).mapToObj(i -> entry("urn:" + i, "https://a.example.com/posts/" + i)).toList();
	}

	static ParsedEntry entry(String guid, String link) {
		return new ParsedEntry(guid, link, "title " + guid, null, null, null);
	}

}
