package io.github.driflux.jboard.reader;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

public record ReaderState(Optional<String> q, Optional<Long> category, Optional<Long> tag, Optional<String> cursor,
		Optional<Long> item) {

	public String url() {
		return UriComponentsBuilder.fromPath("/")
			.queryParamIfPresent("q", q.map(value -> UriUtils.encode(value, StandardCharsets.UTF_8)))
			.queryParamIfPresent("category", category)
			.queryParamIfPresent("tag", tag)
			.queryParamIfPresent("cursor", cursor.map(value -> UriUtils.encode(value, StandardCharsets.UTF_8)))
			.queryParamIfPresent("item", item)
			.build(true)
			.toUriString();
	}

	public String withCategory(Long id) {
		return new ReaderState(q, Optional.ofNullable(id), tag, Optional.empty(), Optional.empty()).url();
	}

	public String withTag(Long id) {
		return new ReaderState(q, category, Optional.ofNullable(id), Optional.empty(), Optional.empty()).url();
	}

	public String withCursor(String token) {
		return new ReaderState(q, category, tag, Optional.of(token), Optional.empty()).url();
	}

	public String withItem(long id) {
		return new ReaderState(q, category, tag, cursor, Optional.of(id)).url() + "#preview";
	}

}
