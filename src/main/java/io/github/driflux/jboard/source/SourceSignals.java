package io.github.driflux.jboard.source;

import java.time.Instant;

public record SourceSignals(SourceLifecycle lifecycle, int consecutiveFailures, boolean movedPermanently,
		Instant lastNewItemAt, Instant createdAt) {
}
