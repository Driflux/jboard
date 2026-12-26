package io.github.driflux.jboard.admin;

import io.github.driflux.jboard.tag.Tag;
import io.github.driflux.jboard.tag.TagRule;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class TagRuleAdmin {

	private final EntityManager entityManager;

	private final TransactionTemplate transactions;

	private final JdbcClient jdbc;

	TagRuleAdmin(EntityManager entityManager, TransactionTemplate transactions, JdbcClient jdbc) {
		this.entityManager = entityManager;
		this.transactions = transactions;
		this.jdbc = jdbc;
	}

	record RuleRow(long id, String keyword, String tag) {
	}

	List<RuleRow> rules() {
		return jdbc.sql("""
				SELECT r.id, r.keyword, t.name
				FROM tag_rule r
				JOIN tag t ON t.id = r.tag_id
				ORDER BY t.name, r.keyword""")
			.query((rs, rowNum) -> new RuleRow(rs.getLong("id"), rs.getString("keyword"), rs.getString("name")))
			.list();
	}

	List<String> tagNames() {
		return jdbc.sql("SELECT name FROM tag ORDER BY name").query(String.class).list();
	}

	Map<String, String> add(TagRuleForm form) {
		return UniqueConflicts.retryingOnce(() -> transactions.execute(status -> {
			Map<String, String> errors = form.errors();
			if (!errors.isEmpty()) {
				return errors;
			}
			Tag tag = tag(form.tag());
			boolean exists = !entityManager
				.createQuery("SELECT r.id FROM TagRule r WHERE r.keyword = :keyword AND r.tag = :tag", Long.class)
				.setParameter("keyword", form.keyword())
				.setParameter("tag", tag)
				.getResultList()
				.isEmpty();
			if (exists) {
				errors.put("keyword", "같은 키워드와 태그의 규칙이 이미 있습니다.");
				return errors;
			}
			entityManager.persist(new TagRule(form.keyword(), tag));
			return errors;
		}));
	}

	void delete(long id) {
		transactions.executeWithoutResult(status -> {
			TagRule rule = entityManager.find(TagRule.class, id);
			if (rule != null) {
				entityManager.remove(rule);
			}
		});
	}

	private Tag tag(String name) {
		Tag existing = entityManager.createQuery("SELECT t FROM Tag t WHERE t.name = :name", Tag.class)
			.setParameter("name", name)
			.getSingleResultOrNull();
		if (existing != null) {
			return existing;
		}
		Tag created = new Tag(name);
		entityManager.persist(created);
		return created;
	}

}
