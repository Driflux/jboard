package io.github.driflux.jboard.reader;

import java.time.Instant;
import java.util.List;

public record ItemCard(long id, String title, String link, String summary, String sourceName, String categoryName,
		Instant listedAt, List<String> tags) {

	public ItemCard {
		tags = List.copyOf(tags);
	}

}
