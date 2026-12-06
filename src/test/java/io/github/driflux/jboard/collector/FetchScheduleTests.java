package io.github.driflux.jboard.collector;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FetchScheduleTests {

	static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");

	FetchSchedule schedule = new FetchSchedule(Duration.ofMinutes(30), Duration.ofHours(24));

	@Test
	void successWaitsOneInterval() {
		assertThat(schedule.afterSuccess(NOW)).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
	}

	@ParameterizedTest
	@CsvSource({ "1, 60", "2, 120", "3, 240", "5, 960", "6, 1440", "10, 1440", "1000, 1440" })
	void failureDoublesPerConsecutiveFailureUpToMaximum(int failures, long expectedMinutes) {
		assertThat(schedule.afterFailure(NOW, failures, Optional.empty())).isEqualTo(NOW.plus(Duration.ofMinutes(expectedMinutes)));
	}

	@Test
	void longerRetryAfterIsHonored() {
		assertThat(schedule.afterFailure(NOW, 1, Optional.of(Duration.ofHours(3)))).isEqualTo(NOW.plus(Duration.ofHours(3)));
	}

	@Test
	void retryAfterLongerThanMaximumBackoffIsHonored() {
		assertThat(schedule.afterFailure(NOW, 1, Optional.of(Duration.ofHours(48)))).isEqualTo(NOW.plus(Duration.ofHours(48)));
	}

	@Test
	void retryAfterOfManyYearsIsHonored() {
		assertThat(schedule.afterFailure(NOW, 1, Optional.of(Duration.ofDays(426)))).isEqualTo(NOW.plus(Duration.ofDays(426)));
	}

	@Test
	void unstorableRetryAfterIsClampedToLatestStorableTime() {
		assertThat(schedule.afterFailure(NOW, 1, Optional.of(Duration.ofSeconds(Long.MAX_VALUE))))
			.isEqualTo(FetchSchedule.LATEST_STORABLE);
	}

	@Test
	void shorterRetryAfterDoesNotShortenBackoff() {
		assertThat(schedule.afterFailure(NOW, 1, Optional.of(Duration.ofMinutes(1)))).isEqualTo(NOW.plus(Duration.ofMinutes(60)));
	}

}
