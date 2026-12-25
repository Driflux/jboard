package io.github.driflux.jboard.source;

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

}
