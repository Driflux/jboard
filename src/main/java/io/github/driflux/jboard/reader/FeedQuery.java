package io.github.driflux.jboard.reader;

import java.util.Optional;

public record FeedQuery(Optional<SearchTerms> search, Optional<Long> categoryId, Optional<Long> tagId,
		Optional<FeedCursor> after) {

	public static FeedQuery latest() {
		return new FeedQuery(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
	}

}
