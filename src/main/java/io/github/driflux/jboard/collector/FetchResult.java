package io.github.driflux.jboard.collector;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;

public sealed interface FetchResult {

	record Fetched(byte[] body, ConditionalHeaders validators, URI uri, Optional<URI> movedPermanentlyTo) implements FetchResult {
	}

	record NotModified(ConditionalHeaders validators, Optional<URI> movedPermanentlyTo) implements FetchResult {
	}

	record Failed(String reason, Optional<Duration> retryAfter) implements FetchResult {

		static Failed of(String reason) {
			return new Failed(reason, Optional.empty());
		}

	}

}
