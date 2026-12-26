package io.github.driflux.jboard.source;

import java.time.Instant;

public record SourceSignals(SourceLifecycle lifecycle, int consecutiveFailures, Instant lastNewItemAt, Instant createdAt) {
}
