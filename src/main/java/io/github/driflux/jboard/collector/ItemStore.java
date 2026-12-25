package io.github.driflux.jboard.collector;

import static io.github.driflux.jboard.item.QItem.item;
import static io.github.driflux.jboard.tag.QTagRule.tagRule;

import com.querydsl.jpa.impl.JPAQueryFactory;
import io.github.driflux.jboard.item.Item;
import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.tag.Tag;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class ItemStore {

	private final EntityManager entityManager;

	private final JPAQueryFactory queryFactory;

	private final TransactionTemplate transactions;

	private final CollectMetrics metrics;

	ItemStore(EntityManager entityManager, JPAQueryFactory queryFactory, PlatformTransactionManager transactionManager,
			CollectMetrics metrics) {
		this.entityManager = entityManager;
		this.queryFactory = queryFactory;
		this.metrics = metrics;
		this.transactions = new TransactionTemplate(transactionManager);
		this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	public int saveNew(Source source, List<ParsedEntry> entries, Instant collectedAt) {
		List<Item> candidates = entries.stream()
			.map(e -> new Item(source, e.guid(), e.link(), e.title(), e.summary(), e.author(), e.publishedAt(), collectedAt))
			.toList();
		if (candidates.isEmpty()) {
			return 0;
		}
		Set<String> knownGuids = new HashSet<>(queryFactory.select(item.guidHash)
			.from(item)
			.where(item.source.id.eq(source.getId()), item.guidHash.in(candidates.stream().map(Item::getGuidHash).toList()))
			.fetch());
		Set<String> knownLinks = new HashSet<>(queryFactory.select(item.linkHash)
			.from(item)
			.where(item.linkHash.in(candidates.stream().map(Item::getLinkHash).toList()))
			.fetch());
		TagRules tagRules = new TagRules(queryFactory.select(tagRule.keyword, tagRule.tag.id)
			.from(tagRule)
			.fetch()
			.stream()
			.map(row -> new TagRules.Rule(row.get(tagRule.keyword), row.get(tagRule.tag.id)))
			.toList());
		int saved = 0;
		for (Item candidate : candidates) {
			if (knownGuids.contains(candidate.getGuidHash()) || knownLinks.contains(candidate.getLinkHash())) {
				continue;
			}
			if (insert(candidate, tagRules)) {
				metrics.countNewItem();
				knownGuids.add(candidate.getGuidHash());
				knownLinks.add(candidate.getLinkHash());
				saved++;
			}
		}
		return saved;
	}

	private boolean insert(Item candidate, TagRules tagRules) {
		try {
			transactions.executeWithoutResult(status -> {
				tagRules.tagIdsFor(candidate.getTitle())
					.forEach(tagId -> candidate.addTag(entityManager.getReference(Tag.class, tagId)));
				entityManager.persist(candidate);
			});
			return true;
		}
		catch (ConstraintViolationException e) {
			if (e.getKind() == ConstraintKind.UNIQUE) {
				return false;
			}
			throw e;
		}
	}

}