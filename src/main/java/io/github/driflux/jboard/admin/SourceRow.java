package io.github.driflux.jboard.admin;

import io.github.driflux.jboard.source.SourceLifecycle;
import java.time.Instant;

public record SourceRow(long id, String name, String feedUrl, String categoryName, SourceLifecycle lifecycle,
		Instant lastSuccessAt, int consecutiveFailures, String lastError, long itemCount) {
}
