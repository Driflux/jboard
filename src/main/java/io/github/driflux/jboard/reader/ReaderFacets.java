package io.github.driflux.jboard.reader;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class ReaderFacets {

	static final int POPULAR_TAG_LIMIT = 20;

	private final JdbcClient jdbc;

	ReaderFacets(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public List<Facet> categories() {
		return jdbc.sql("""
				SELECT c.id, c.name
				FROM category c
				WHERE EXISTS (SELECT 1 FROM source s JOIN item i ON i.source_id = s.id WHERE s.category_id = c.id)
				ORDER BY c.name""")
			.query((rs, rowNum) -> new Facet(rs.getLong("id"), rs.getString("name")))
			.list();
	}

	public List<Facet> popularTags() {
		return jdbc.sql("""
				SELECT t.id, t.name
				FROM item_tag it
				JOIN tag t ON t.id = it.tag_id
				GROUP BY t.id, t.name
				ORDER BY COUNT(*) DESC, t.name
				LIMIT :limit""")
			.param("limit", POPULAR_TAG_LIMIT)
			.query((rs, rowNum) -> new Facet(rs.getLong("id"), rs.getString("name")))
			.list();
	}

	public Optional<String> categoryName(long id) {
		return jdbc.sql("SELECT name FROM category WHERE id = ?").param(id).query(String.class).optional();
	}

	public Optional<String> tagName(long id) {
		return jdbc.sql("SELECT name FROM tag WHERE id = ?").param(id).query(String.class).optional();
	}

}
