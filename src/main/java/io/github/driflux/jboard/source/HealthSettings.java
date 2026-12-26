package io.github.driflux.jboard.source;

import io.github.driflux.jboard.source.HealthThresholds.Overrides;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class HealthSettings {

	private final JdbcClient jdbc;

	HealthSettings(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public HealthThresholds defaults() {
		return jdbc.sql("SELECT unstable_failures, broken_failures, dormant_days FROM health_threshold WHERE id = 1")
			.query((rs, rowNum) -> new HealthThresholds(rs.getInt("unstable_failures"), rs.getInt("broken_failures"),
					rs.getInt("dormant_days")))
			.single();
	}

	public void updateDefaults(HealthThresholds thresholds) {
		jdbc.sql("UPDATE health_threshold SET unstable_failures = ?, broken_failures = ?, dormant_days = ? WHERE id = 1")
			.params(thresholds.unstableFailures(), thresholds.brokenFailures(), thresholds.dormantDays())
			.update();
	}

	public Optional<SourceOverrides> overrides(long sourceId) {
		return jdbc.sql("SELECT name, unstable_failures, broken_failures, dormant_days FROM source WHERE id = ?")
			.param(sourceId)
			.query((rs, rowNum) -> new SourceOverrides(rs.getString("name"),
					new Overrides(rs.getObject("unstable_failures", Integer.class), rs.getObject("broken_failures", Integer.class),
							rs.getObject("dormant_days", Integer.class))))
			.optional();
	}

	public boolean updateOverrides(long sourceId, Overrides overrides) {
		return jdbc.sql("UPDATE source SET unstable_failures = ?, broken_failures = ?, dormant_days = ? WHERE id = ?")
			.params(overrides.unstableFailures(), overrides.brokenFailures(), overrides.dormantDays(), sourceId)
			.update() == 1;
	}

	public record SourceOverrides(String sourceName, Overrides values) {
	}

}
