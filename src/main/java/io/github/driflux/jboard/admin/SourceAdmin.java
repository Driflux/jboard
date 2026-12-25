package io.github.driflux.jboard.admin;

import io.github.driflux.jboard.collector.FeedCollector;
import io.github.driflux.jboard.source.Category;
import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.source.SourceType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class SourceAdmin {

	private final EntityManager entityManager;

	private final TransactionTemplate transactions;

	private final FeedCollector collector;

	private final Clock clock;

	SourceAdmin(EntityManager entityManager, TransactionTemplate transactions, FeedCollector collector, Clock clock) {
		this.entityManager = entityManager;
		this.transactions = transactions;
		this.collector = collector;
		this.clock = clock;
	}

	Map<String, String> register(SourceForm form) {
		return UniqueConflicts.retryingOnce(() -> transactions.execute(status -> {
			Map<String, String> errors = errorsWithUniqueFeed(form, Optional.empty());
			if (errors.isEmpty()) {
				entityManager.persist(new Source(SourceType.RSS, form.name(), form.siteUrl(), form.feedUrl(),
						category(form.category()), clock.instant()));
			}
			return errors;
		}));
	}

	Map<String, String> update(long id, SourceForm form) {
		return edit(id, source -> form);
	}

	Map<String, String> acceptMove(long id, String suggestedFeedUrl) {
		return collector.whileNotCollecting(id, () -> edit(id, source -> {
			if (!suggestedFeedUrl.equals(source.getMovedToUrl())) {
				throw new IllegalStateException("source " + id + " has no move suggestion for the submitted url");
			}
			return new SourceForm(source.getName(), source.getSiteUrl(), suggestedFeedUrl, source.getCategory().getName());
		})).orElseGet(() -> Map.of("collecting", "지금 이 출처를 수집하고 있습니다. 잠시 뒤 다시 시도해 주세요."));
	}

	private Map<String, String> edit(long id, Function<Source, SourceForm> formOf) {
		return UniqueConflicts.retryingOnce(() -> transactions.execute(status -> {
			Source source = lock(id);
			SourceForm form = formOf.apply(source);
			Map<String, String> errors = errorsWithUniqueFeed(form, Optional.of(id));
			if (errors.isEmpty()) {
				source.edit(form.name(), form.siteUrl(), form.feedUrl(), category(form.category()), clock.instant());
			}
			return errors;
		}));
	}

	SourceForm form(long id) {
		return transactions.execute(status -> {
			Source source = find(id);
			return new SourceForm(source.getName(), source.getSiteUrl(), source.getFeedUrl(), source.getCategory().getName());
		});
	}

	void pause(long id) {
		change(id, Source::pause);
	}

	void resume(long id) {
		change(id, Source::resume);
	}

	void archive(long id) {
		change(id, Source::archive);
	}

	CollectOutcome collectNow(long id) {
		long before = transactions.execute(status -> {
			requireCollectable(find(id));
			return itemCount(id);
		});
		FeedCollector.Run run = collector.collectUnlessWaiting(id);
		return transactions.execute(status -> {
			Source source = find(id);
			return switch (run) {
				case BUSY -> new CollectOutcome.InProgress();
				case DISCARDED -> new CollectOutcome.Discarded();
				case SKIPPED -> {
					requireCollectable(source);
					yield new CollectOutcome.Waiting(source.getNextFetchAt());
				}
				case DONE -> Optional.ofNullable(source.getLastError())
					.<CollectOutcome>map(CollectOutcome.Failed::new)
					.orElseGet(() -> new CollectOutcome.Collected(itemCount(id) - before));
			};
		});
	}

	private static void requireCollectable(Source source) {
		if (!source.getLifecycle().canCollect()) {
			throw new IllegalStateException(source.getLifecycle() + " cannot be collected");
		}
	}

	sealed interface CollectOutcome {

		record Collected(long newItems) implements CollectOutcome {
		}

		record Failed(String error) implements CollectOutcome {
		}

		record Waiting(Instant until) implements CollectOutcome {
		}

		record InProgress() implements CollectOutcome {
		}

		record Discarded() implements CollectOutcome {
		}

	}

	private void change(long id, Consumer<Source> transition) {
		transactions.executeWithoutResult(status -> transition.accept(lock(id)));
	}

	private Source lock(long id) {
		Source source = entityManager.find(Source.class, id, LockModeType.PESSIMISTIC_WRITE);
		if (source == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
		return source;
	}

	private Source find(long id) {
		Source source = entityManager.find(Source.class, id);
		if (source == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
		return source;
	}

	private long itemCount(long sourceId) {
		return entityManager.createQuery("SELECT COUNT(i) FROM Item i WHERE i.source.id = :id", Long.class)
			.setParameter("id", sourceId)
			.getSingleResult();
	}

	private Map<String, String> errorsWithUniqueFeed(SourceForm form, Optional<Long> self) {
		Map<String, String> errors = form.errors();
		if (!errors.containsKey("feedUrl")) {
			boolean taken = entityManager
				.createQuery("SELECT s.id FROM Source s WHERE s.feedUrl = :feedUrl", Long.class)
				.setParameter("feedUrl", form.feedUrl())
				.getResultStream()
				.anyMatch(id -> self.map(own -> !own.equals(id)).orElse(true));
			if (taken) {
				errors.put("feedUrl", "이미 등록된 피드 주소입니다.");
			}
		}
		return errors;
	}

	private Category category(String name) {
		return entityManager.createQuery("SELECT c FROM Category c WHERE c.name = :name", Category.class)
			.setParameter("name", name)
			.getResultStream()
			.findFirst()
			.orElseGet(() -> {
				Category created = new Category(name);
				entityManager.persist(created);
				return created;
			});
	}

}
