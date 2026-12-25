package io.github.driflux.jboard.source;

import io.github.driflux.jboard.source.HealthThresholds.Overrides;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class SourceRows {

	private final JdbcClient jdbc;

	private final HealthSettings settings;

	private final Clock clock;

	SourceRows(JdbcClient jdbc, HealthSettings settings, Clock clock) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.clock = clock;
	}

	public List<SourceRow> all() {
		HealthThresholds defaults = settings.defaults();
		Instant now = clock.instant();
		return jdbc.sql("""
				SELECT s.id, s.name, s.feed_url, c.name AS category_name, s.lifecycle, s.created_at, s.last_success_at,
				       s.consecutive_failures, s.last_error, s.moved_to_url, s.unstable_failures, s.broken_failures, s.dormant_days,
				       (SELECT MAX(i.listed_at) FROM item i WHERE i.source_id = s.id) AS last_new_item_at,
				       (SELECT COUNT(*) FROM item i WHERE i.source_id = s.id) AS item_count
				FROM source s
				JOIN category c ON c.id = s.category_id
				ORDER BY s.name, s.id""")
			.query((rs, rowNum) -> {
				SourceLifecycle lifecycle = SourceLifecycle.valueOf(rs.getString("lifecycle"));
				int failures = rs.getInt("consecutive_failures");
				Instant lastNewItemAt = instant(rs, "last_new_item_at");
				String movedToUrl = rs.getString("moved_to_url");
				HealthThresholds thresholds = defaults.overriddenBy(new Overrides(rs.getObject("unstable_failures", Integer.class),
						rs.getObject("broken_failures", Integer.class), rs.getObject("dormant_days", Integer.class)));
				SourceHealth health = SourceHealth.of(
						new SourceSignals(lifecycle, failures, movedToUrl != null, lastNewItemAt, instant(rs, "created_at")), thresholds, now);
				return new SourceRow(rs.getLong("id"), rs.getString("name"), rs.getString("feed_url"),
						rs.getString("category_name"), lifecycle, health, instant(rs, "last_success_at"), lastNewItemAt, failures,
						rs.getString("last_error"), movedToUrl, rs.getLong("item_count"));
			})
			.list();
	}

	public List<String> categoryNames() {
		return jdbc.sql("SELECT name FROM category ORDER BY name").query(String.class).list();
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		LocalDateTime time = rs.getObject(column, LocalDateTime.class);
		return time == null ? null : time.toInstant(ZoneOffset.UTC);
	}

}
