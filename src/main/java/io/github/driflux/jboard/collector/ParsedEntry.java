package io.github.driflux.jboard.collector;

import java.time.Instant;

public record ParsedEntry(String guid, String link, String title, String summary, String author, Instant publishedAt) {
}
