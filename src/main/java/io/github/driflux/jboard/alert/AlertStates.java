package io.github.driflux.jboard.alert;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class AlertStates {

	record AlertState(String subject, String state, boolean digestPending) {
	}

	private final JdbcClient jdbc;

	private final Clock clock;

	AlertStates(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	Map<String, AlertState> all() {
		return jdbc.sql("SELECT subject, state, digest_pending FROM alert_state")
			.query((rs, rowNum) -> new AlertState(rs.getString("subject"), rs.getString("state"), rs.getBoolean("digest_pending")))
			.list()
			.stream()
			.collect(Collectors.toMap(AlertState::subject, state -> state));
	}

	Optional<String> state(String subject) {
		return jdbc.sql("SELECT state FROM alert_state WHERE subject = ?").param(subject).query(String.class).optional();
	}

	void save(String subject, String state, boolean digestPending) {
		jdbc.sql("""
				INSERT INTO alert_state (subject, state, digest_pending, updated_at) VALUES (?, ?, ?, ?)
				ON DUPLICATE KEY UPDATE state = VALUES(state), digest_pending = VALUES(digest_pending), updated_at = VALUES(updated_at)""")
			.params(subject, state, digestPending, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
			.update();
	}

	void clearDigest(Collection<String> subjects) {
		if (!subjects.isEmpty()) {
			jdbc.sql("UPDATE alert_state SET digest_pending = FALSE WHERE subject IN (:subjects)").param("subjects", subjects).update();
		}
	}

}
