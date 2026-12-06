package io.github.driflux.jboard.collector;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

record FetchSchedule(Duration interval, Duration maxBackoff) {

	static final Instant LATEST_STORABLE = Instant.parse("9999-12-31T23:59:59Z");

	private static final int MAX_DOUBLINGS = 30;

	Instant afterSuccess(Instant now) {
		return now.plus(interval);
	}

	Instant afterFailure(Instant now, int consecutiveFailures, Optional<Duration> retryAfter) {
		Duration backoff = interval.multipliedBy(1L << Math.min(consecutiveFailures, MAX_DOUBLINGS));
		Instant backoffAt = now.plus(backoff.compareTo(maxBackoff) > 0 ? maxBackoff : backoff);
		return retryAfter.map(requested -> requested.compareTo(Duration.between(now, LATEST_STORABLE)) > 0 ? LATEST_STORABLE
				: now.plus(requested))
			.filter(retryAt -> retryAt.isAfter(backoffAt))
			.orElse(backoffAt);
	}

}
