package io.github.driflux.jboard.alert;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class NewItemsAlert {

	static final String SUBJECT = "new-items";

	enum Flow {

		FLOWING, QUIET

	}

	private final JdbcClient jdbc;

	private final AlertStates states;

	private final Notifier notifier;

	private final Duration window;

	private final Clock clock;

	NewItemsAlert(JdbcClient jdbc, AlertStates states, Notifier notifier, AlertProperties properties, Clock clock) {
		this.jdbc = jdbc;
		this.states = states;
		this.notifier = notifier;
		this.window = properties.quietWindow();
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "${jboard.alert.check-interval}", initialDelayString = "${jboard.alert.check-interval}")
	public void check() {
		Flow flow = currentFlow();
		if (states.state(SUBJECT).map(flow.name()::equals).orElse(false)) {
			return;
		}
		if (flow == Flow.QUIET && !notifier.send("[jboard] 최근 " + describe(window) + " 동안 새 글이 0건입니다. 수집이 멈췄는지 확인하세요.")) {
			return;
		}
		states.save(SUBJECT, flow.name(), false);
	}

	private Flow currentFlow() {
		boolean collecting = jdbc.sql("SELECT EXISTS (SELECT 1 FROM source WHERE lifecycle = 'ACTIVE')").query(Boolean.class).single();
		if (!collecting) {
			return Flow.FLOWING;
		}
		boolean recent = jdbc.sql("SELECT EXISTS (SELECT 1 FROM item WHERE collected_at >= ?)")
			.param(LocalDateTime.ofInstant(clock.instant().minus(window), ZoneOffset.UTC))
			.query(Boolean.class)
			.single();
		return recent ? Flow.FLOWING : Flow.QUIET;
	}

	static String describe(Duration window) {
		if (window.toSecondsPart() != 0) {
			return window.toSeconds() + "초";
		}
		if (window.toMinutesPart() != 0) {
			return window.toMinutes() + "분";
		}
		return window.toHours() + "시간";
	}

}
