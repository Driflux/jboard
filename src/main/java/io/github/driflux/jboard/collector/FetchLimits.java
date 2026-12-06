package io.github.driflux.jboard.collector;

import java.time.Duration;

record FetchLimits(Duration connectTimeout, Duration totalTimeout, long maxBodyBytes, int maxRedirects) {

	static final FetchLimits DEFAULT = new FetchLimits(Duration.ofSeconds(5), Duration.ofSeconds(15), 5L * 1024 * 1024, 5);

}
