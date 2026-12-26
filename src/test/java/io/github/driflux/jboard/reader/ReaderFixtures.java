package io.github.driflux.jboard.reader;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;

class ReaderFixtures {

	static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");

	private static final AtomicLong sequence = new AtomicLong();

	private final JdbcClient jdbc;

	ReaderFixtures(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void clear() {
		jdbc.sql("DELETE FROM item_tag").update();
		jdbc.sql("DELETE FROM item").update();
		jdbc.sql("DELETE FROM tag_rule").update();
		jdbc.sql("DELETE FROM tag").update();
		jdbc.sql("DELETE FROM source").update();
		jdbc.sql("DELETE FROM category").update();
	}

	long category(String name) {
		jdbc.sql("INSERT INTO category (name) VALUES (?)").param(name).update();
		return jdbc.sql("SELECT id FROM category WHERE name = ?").param(name).query(Long.class).single();
	}

	long tag(String name) {
		jdbc.sql("INSERT INTO tag (name) VALUES (?)").param(name).update();
		return jdbc.sql("SELECT id FROM tag WHERE name = ?").param(name).query(Long.class).single();
	}

	void tagItem(long itemId, long tagId) {
		jdbc.sql("INSERT INTO item_tag (item_id, tag_id) VALUES (?, ?)").params(itemId, tagId).update();
	}

	long source(String name, long categoryId) {
		String feedUrl = "https://example.com/feeds/" + sequence.incrementAndGet();
		jdbc.sql("""
				INSERT INTO source (type, name, site_url, feed_url, category_id, next_fetch_at, consecutive_failures, created_at, updated_at)
				VALUES ('RSS', ?, 'https://example.com', ?, ?, ?, 0, ?, ?)""")
			.params(name, feedUrl, categoryId, utc(NOW), utc(NOW), utc(NOW))
			.update();
		return jdbc.sql("SELECT id FROM source WHERE feed_url = ?").param(feedUrl).query(Long.class).single();
	}

	long item(long sourceId, String title, String summary, Instant publishedAt) {
		String link = "https://example.com/posts/" + sequence.incrementAndGet();
		jdbc.sql("""
				INSERT INTO item (source_id, guid, guid_hash, link, link_hash, title, summary, published_at, collected_at)
				VALUES (?, ?, SHA2(?, 256), ?, SHA2(?, 256), ?, ?, ?, ?)""")
			.params(sourceId, link, link, link, link, title, summary, publishedAt == null ? null : utc(publishedAt), utc(NOW))
			.update();
		return jdbc.sql("SELECT id FROM item WHERE link = ?").param(link).query(Long.class).single();
	}

	static LocalDateTime utc(Instant instant) {
		return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

}
