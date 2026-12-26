package io.github.driflux.jboard.source;

import java.util.Objects;

public record HealthThresholds(int unstableFailures, int brokenFailures, int dormantDays) {

	public HealthThresholds overriddenBy(Overrides overrides) {
		return new HealthThresholds(Objects.requireNonNullElse(overrides.unstableFailures(), unstableFailures),
				Objects.requireNonNullElse(overrides.brokenFailures(), brokenFailures),
				Objects.requireNonNullElse(overrides.dormantDays(), dormantDays));
	}

	public record Overrides(Integer unstableFailures, Integer brokenFailures, Integer dormantDays) {
	}

}
