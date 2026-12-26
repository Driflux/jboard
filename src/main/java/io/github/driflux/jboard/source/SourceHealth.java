package io.github.driflux.jboard.source;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public enum SourceHealth {

	HEALTHY("정상"), UNSTABLE("불안정"), BROKEN("끊김"), DORMANT("휴면"), MOVED("주소 이전"), PAUSED("일시정지"), ARCHIVED("보관");

	private final String label;

	SourceHealth(String label) {
		this.label = label;
	}

	public String label() {
		return label;
	}

	public static SourceHealth of(SourceSignals signals, HealthThresholds thresholds, Instant now) {
		return switch (signals.lifecycle()) {
			case PAUSED -> PAUSED;
			case ARCHIVED -> ARCHIVED;
			case ACTIVE -> ofCollecting(signals, thresholds, now);
		};
	}

	private static SourceHealth ofCollecting(SourceSignals signals, HealthThresholds thresholds, Instant now) {
		if (signals.consecutiveFailures() >= thresholds.brokenFailures()) {
			return BROKEN;
		}
		if (signals.consecutiveFailures() >= thresholds.unstableFailures()) {
			return UNSTABLE;
		}
		if (signals.movedPermanently()) {
			return MOVED;
		}
		Instant quietSince = Objects.requireNonNullElse(signals.lastNewItemAt(), signals.createdAt());
		if (!quietSince.plus(Duration.ofDays(thresholds.dormantDays())).isAfter(now)) {
			return DORMANT;
		}
		return HEALTHY;
	}

}
