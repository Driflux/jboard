package io.github.driflux.jboard.source;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.driflux.jboard.source.HealthThresholds.Overrides;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SourceHealthTests {

	static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");

	static final HealthThresholds DEFAULTS = new HealthThresholds(2, 5, 90);

	static final Instant RECENT = NOW.minus(Duration.ofDays(1));

	@Test
	void collectingSourceWithRecentItemsAndNoFailuresIsHealthy() {
		assertThat(health(SourceLifecycle.ACTIVE, 0, RECENT)).isEqualTo(SourceHealth.HEALTHY);
		assertThat(health(SourceLifecycle.ACTIVE, 1, RECENT)).isEqualTo(SourceHealth.HEALTHY);
	}

	@Test
	void consecutiveFailuresMakeASourceUnstableAndThenBroken() {
		assertThat(health(SourceLifecycle.ACTIVE, 2, RECENT)).isEqualTo(SourceHealth.UNSTABLE);
		assertThat(health(SourceLifecycle.ACTIVE, 4, RECENT)).isEqualTo(SourceHealth.UNSTABLE);
		assertThat(health(SourceLifecycle.ACTIVE, 5, RECENT)).isEqualTo(SourceHealth.BROKEN);
	}

	@Test
	void sourceWithoutNewItemsForDormantDaysIsDormant() {
		assertThat(health(SourceLifecycle.ACTIVE, 0, NOW.minus(Duration.ofDays(90)))).isEqualTo(SourceHealth.DORMANT);
		assertThat(health(SourceLifecycle.ACTIVE, 0, NOW.minus(Duration.ofDays(89)))).isEqualTo(SourceHealth.HEALTHY);
	}

	@Test
	void sourceThatNeverHadItemsCountsQuietTimeFromRegistration() {
		SourceSignals justRegistered = new SourceSignals(SourceLifecycle.ACTIVE, 0, false, null, RECENT);
		SourceSignals longEmpty = new SourceSignals(SourceLifecycle.ACTIVE, 0, false, null, NOW.minus(Duration.ofDays(120)));

		assertThat(SourceHealth.of(justRegistered, DEFAULTS, NOW)).isEqualTo(SourceHealth.HEALTHY);
		assertThat(SourceHealth.of(longEmpty, DEFAULTS, NOW)).isEqualTo(SourceHealth.DORMANT);
	}

	@Test
	void failuresOutweighDormancy() {
		Instant quiet = NOW.minus(Duration.ofDays(400));

		assertThat(health(SourceLifecycle.ACTIVE, 2, quiet)).isEqualTo(SourceHealth.UNSTABLE);
		assertThat(health(SourceLifecycle.ACTIVE, 5, quiet)).isEqualTo(SourceHealth.BROKEN);
	}

	@Test
	void lifecycleChosenByTheAdminOutweighsCollectionSignals() {
		assertThat(health(SourceLifecycle.PAUSED, 9, NOW.minus(Duration.ofDays(400)))).isEqualTo(SourceHealth.PAUSED);
		assertThat(health(SourceLifecycle.ARCHIVED, 9, RECENT)).isEqualTo(SourceHealth.ARCHIVED);
	}

	@Test
	void perSourceOverridesReplaceOnlyTheValuesTheySet() {
		HealthThresholds releaseNotes = DEFAULTS.overriddenBy(new Overrides(null, null, 365));
		SourceSignals quietForHalfAYear = new SourceSignals(SourceLifecycle.ACTIVE, 2, false, NOW.minus(Duration.ofDays(180)), RECENT);

		assertThat(releaseNotes).isEqualTo(new HealthThresholds(2, 5, 365));
		assertThat(SourceHealth.of(quietForHalfAYear, releaseNotes, NOW)).isEqualTo(SourceHealth.UNSTABLE);
		assertThat(SourceHealth.of(new SourceSignals(SourceLifecycle.ACTIVE, 0, false, NOW.minus(Duration.ofDays(180)), RECENT),
				releaseNotes, NOW)).isEqualTo(SourceHealth.HEALTHY);
	}

	@Test
	void brokenWinsWhenTheUnstableThresholdIsNotBelowTheBrokenOne() {
		HealthThresholds noUnstableStep = DEFAULTS.overriddenBy(new Overrides(3, 3, null));

		assertThat(SourceHealth.of(new SourceSignals(SourceLifecycle.ACTIVE, 3, false, RECENT, RECENT), noUnstableStep, NOW))
			.isEqualTo(SourceHealth.BROKEN);
	}

	@Test
	void permanentRedirectMarksAMoveBelowFailuresAndAboveDormancy() {
		Instant quiet = NOW.minus(Duration.ofDays(400));

		assertThat(SourceHealth.of(new SourceSignals(SourceLifecycle.ACTIVE, 0, true, quiet, RECENT), DEFAULTS, NOW))
			.isEqualTo(SourceHealth.MOVED);
		assertThat(SourceHealth.of(new SourceSignals(SourceLifecycle.ACTIVE, 2, true, RECENT, RECENT), DEFAULTS, NOW))
			.isEqualTo(SourceHealth.UNSTABLE);
		assertThat(SourceHealth.of(new SourceSignals(SourceLifecycle.PAUSED, 0, true, RECENT, RECENT), DEFAULTS, NOW))
			.isEqualTo(SourceHealth.PAUSED);
	}

	static SourceHealth health(SourceLifecycle lifecycle, int failures, Instant lastNewItemAt) {
		return SourceHealth.of(new SourceSignals(lifecycle, failures, false, lastNewItemAt, RECENT), DEFAULTS, NOW);
	}

}
