package io.github.driflux.jboard.reader;

import java.util.List;
import java.util.Optional;

public record FeedPage(List<ItemCard> items, Optional<FeedCursor> next) {

	public FeedPage {
		items = List.copyOf(items);
	}

}
