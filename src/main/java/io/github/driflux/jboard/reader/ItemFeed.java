package io.github.driflux.jboard.reader;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class ItemFeed {

	static final int PAGE_SIZE = 30;

	private static final String SELECT_CARDS = """
			SELECT i.id, i.title, i.link, i.summary, i.listed_at, s.name AS source_name, c.name AS category_name
			FROM item i
			JOIN source s ON s.id = i.source_id
			JOIN category c ON c.id = s.category_id
			WHERE TRUE""";

	private final JdbcClient jdbc;

	ItemFeed(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public FeedPage page(FeedQuery query) {
		StringBuilder sql = new StringBuilder(SELECT_CARDS);
		Map<String, Object> params = new HashMap<>();
		query.search().ifPresent(search -> {
			sql.append(" AND MATCH (i.title, i.summary) AGAINST (:search IN BOOLEAN MODE)");
			params.put("search", search.booleanQuery());
		});
		query.categoryId().ifPresent(categoryId -> {
			sql.append(" AND s.category_id = :categoryId");
			params.put("categoryId", categoryId);
		});
		query.tagId().ifPresent(tagId -> {
			sql.append(" AND EXISTS (SELECT 1 FROM item_tag it WHERE it.item_id = i.id AND it.tag_id = :tagId)");
			params.put("tagId", tagId);
		});
		query.after().ifPresent(cursor -> {
			sql.append(" AND (i.listed_at < :afterAt OR (i.listed_at = :afterAt AND i.id < :afterId))");
			params.put("afterAt", utc(cursor.listedAt()));
			params.put("afterId", cursor.id());
		});
		sql.append(" ORDER BY i.listed_at DESC, i.id DESC LIMIT :limit");
		params.put("limit", PAGE_SIZE + 1);
		List<Row> rows = jdbc.sql(sql.toString()).params(params).query(ItemFeed::row).list();
		List<Row> page = rows.size() > PAGE_SIZE ? rows.subList(0, PAGE_SIZE) : rows;
		Optional<FeedCursor> next = rows.size() > PAGE_SIZE ? Optional.of(page.getLast().cursor()) : Optional.empty();
		return new FeedPage(cards(page), next);
	}

	public Optional<ItemCard> card(long id) {
		List<Row> rows = jdbc.sql(SELECT_CARDS + " AND i.id = :id").param("id", id).query(ItemFeed::row).list();
		return cards(rows).stream().findFirst();
	}

	private List<ItemCard> cards(List<Row> rows) {
		Map<Long, List<String>> tags = tagsOf(rows);
		return rows.stream().map(row -> row.toCard(tags.getOrDefault(row.id(), List.of()))).toList();
	}

	private Map<Long, List<String>> tagsOf(List<Row> rows) {
		if (rows.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("""
				SELECT it.item_id, t.name
				FROM item_tag it
				JOIN tag t ON t.id = it.tag_id
				WHERE it.item_id IN (:ids)
				ORDER BY t.name""")
			.param("ids", rows.stream().map(Row::id).toList())
			.query((rs, rowNum) -> Map.entry(rs.getLong("item_id"), rs.getString("name")))
			.list()
			.stream()
			.collect(Collectors.groupingBy(Map.Entry::getKey,
					Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
	}

	private static Row row(ResultSet rs, int rowNum) throws SQLException {
		return new Row(rs.getLong("id"), rs.getString("title"), rs.getString("link"), rs.getString("summary"),
				rs.getString("source_name"), rs.getString("category_name"),
				rs.getObject("listed_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
	}

	private static LocalDateTime utc(Instant instant) {
		return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	private record Row(long id, String title, String link, String summary, String sourceName, String categoryName,
			Instant listedAt) {

		ItemCard toCard(List<String> tags) {
			return new ItemCard(id, title, link, summary, sourceName, categoryName, listedAt, tags);
		}

		FeedCursor cursor() {
			return new FeedCursor(listedAt, id);
		}

	}

}
