package io.github.driflux.jboard.admin;

import io.github.driflux.jboard.source.SourceLifecycle;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class SourceRows {

	private final JdbcClient jdbc;

	SourceRows(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<SourceRow> all() {
		return jdbc.sql("""
				SELECT s.id, s.name, s.feed_url, c.name AS category_name, s.lifecycle, s.last_success_at,
				       s.consecutive_failures, s.last_error,
				       (SELECT COUNT(*) FROM item i WHERE i.source_id = s.id) AS item_count
				FROM source s
				JOIN category c ON c.id = s.category_id
				ORDER BY s.name, s.id""")
			.query((rs, rowNum) -> new SourceRow(rs.getLong("id"), rs.getString("name"), rs.getString("feed_url"),
					rs.getString("category_name"), SourceLifecycle.valueOf(rs.getString("lifecycle")),
					Optional.ofNullable(rs.getObject("last_success_at", LocalDateTime.class))
						.map(time -> time.toInstant(ZoneOffset.UTC))
						.orElse(null),
					rs.getInt("consecutive_failures"), rs.getString("last_error"), rs.getLong("item_count")))
			.list();
	}

	List<String> categoryNames() {
		return jdbc.sql("SELECT name FROM category ORDER BY name").query(String.class).list();
	}

}
