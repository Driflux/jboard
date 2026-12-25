package io.github.driflux.jboard.source;

import java.time.Instant;

public record SourceRow(long id, String name, String feedUrl, String categoryName, SourceLifecycle lifecycle,
		SourceHealth health, Instant lastSuccessAt, Instant lastNewItemAt, int consecutiveFailures, String lastError,
		String movedToUrl, long itemCount) {
}
