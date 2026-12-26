package io.github.driflux.jboard.reader;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.driflux.jboard.TestcontainersConfiguration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ItemFeedTests {

	static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");

	@Autowired
	ItemFeed feed;

	@Autowired
	JdbcClient jdbc;

	long backend;

	long infra;

	long source;

	@BeforeEach
	void setUp() {
		jdbc.sql("DELETE FROM item_tag").update();
		jdbc.sql("DELETE FROM item").update();
		jdbc.sql("DELETE FROM tag_rule").update();
		jdbc.sql("DELETE FROM tag").update();
		jdbc.sql("DELETE FROM source").update();
		jdbc.sql("DELETE FROM category").update();
		backend = category("backend");
		infra = category("infra");
		source = source("백엔드 블로그", backend);
	}

	@Test
	void findsKoreanWordsInTitleAndSummary() {
		long kubernetes = item(source, "쿠버네티스 운영 가이드", "클러스터 업그레이드 절차", NOW);
		long kafka = item(source, "카프카 컨슈머 지연 줄이기", "파티션 리밸런싱을 피하는 설정", NOW.minusSeconds(60));
		item(source, "MySQL 인덱스 설계", "복합 인덱스 순서", NOW.minusSeconds(120));

		assertThat(ids(search("쿠버네티스"))).containsExactly(kubernetes);
		assertThat(ids(search("리밸런싱"))).containsExactly(kafka);
		assertThat(ids(search("버네티"))).containsExactly(kubernetes);
	}

	@Test
	void requiresEveryTerm() {
		long kafka = item(source, "카프카 컨슈머 지연 줄이기", null, NOW);
		item(source, "카프카 프로듀서 배치 설정", null, NOW.minusSeconds(60));

		assertThat(ids(search("카프카 컨슈머"))).containsExactly(kafka);
	}

	@Test
	void findsEnglishWordsContainingDefaultStopwordLetters() {
		long amazon = item(source, "AI coding agents on Amazon EC2 Mac", null, NOW);
		item(source, "Zookeeper ensemble sizing", null, NOW.minusSeconds(60));

		assertThat(ids(search("AI"))).containsExactly(amazon);
		assertThat(ids(search("amazon"))).containsExactly(amazon);
		assertThat(ids(search("coding agents"))).containsExactly(amazon);
	}

	@Test
	void treatsBooleanOperatorsAsPlainText() {
		long kafka = item(source, "카프카 컨슈머 지연 줄이기", null, NOW);

		assertThat(ids(search("+카프카 -\"(컨슈머*) ~@3 <>"))).containsExactly(kafka);
	}

	@Test
	void pagesThroughItemsSharingOneTimestampWithoutGapsOrRepeats() {
		Instant sameMicrosecond = NOW.minus(1, ChronoUnit.DAYS).plusNanos(123_456_000);
		long older = item(source, "더 오래된 글", null, sameMicrosecond.minusSeconds(1));
		List<Long> sameTime = IntStream.range(0, ItemFeed.PAGE_SIZE + 5)
			.mapToObj(n -> item(source, "글 " + n, null, sameMicrosecond))
			.toList();

		FeedPage first = feed.page(FeedQuery.latest());
		Optional<FeedCursor> after = FeedCursor.parse(first.next().orElseThrow().token());
		FeedPage second = feed.page(new FeedQuery(Optional.empty(), Optional.empty(), Optional.empty(), after));

		assertThat(first.items()).hasSize(ItemFeed.PAGE_SIZE);
		assertThat(first.items()).allSatisfy(card -> assertThat(card.listedAt()).isEqualTo(sameMicrosecond));
		assertThat(second.items()).hasSize(6);
		assertThat(second.next()).isEmpty();
		assertThat(Stream.concat(ids(first).stream(), ids(second).stream()))
			.containsExactlyElementsOf(Stream.concat(sameTime.reversed().stream(), Stream.of(older)).toList());
	}

	@Test
	void listsByPublishedTimeButNeverAfterCollection() {
		long future = item(source, "미래 시각을 적은 글", null, NOW.plus(30, ChronoUnit.DAYS));
		long undated = item(source, "날짜 없는 글", null, null);
		long older = item(source, "어제 글", null, NOW.minus(1, ChronoUnit.DAYS));

		FeedPage page = feed.page(FeedQuery.latest());

		assertThat(ids(page)).containsExactly(undated, future, older);
		assertThat(page.items().get(1).listedAt()).isEqualTo(NOW);
		assertThat(page.items().get(2).listedAt()).isEqualTo(NOW.minus(1, ChronoUnit.DAYS));
	}

	@Test
	void filtersByCategoryAndTag() {
		long infraSource = source("인프라 블로그", infra);
		long backendItem = item(source, "스프링 트랜잭션", null, NOW);
		long infraItem = item(infraSource, "테라폼 모듈", null, NOW.minusSeconds(60));
		long tag = tag("iac");
		jdbc.sql("INSERT INTO item_tag (item_id, tag_id) VALUES (?, ?)").params(infraItem, tag).update();

		FeedPage byCategory = feed.page(new FeedQuery(Optional.empty(), Optional.of(backend), Optional.empty(), Optional.empty()));
		FeedPage byTag = feed.page(new FeedQuery(Optional.empty(), Optional.empty(), Optional.of(tag), Optional.empty()));

		assertThat(ids(byCategory)).containsExactly(backendItem);
		assertThat(ids(byTag)).containsExactly(infraItem);
		ItemCard card = byTag.items().getFirst();
		assertThat(card.sourceName()).isEqualTo("인프라 블로그");
		assertThat(card.categoryName()).isEqualTo("infra");
		assertThat(card.tags()).containsExactly("iac");
	}

	@Test
	void keepsSearchAndFiltersOnNextPage() {
		long infraSource = source("인프라 블로그", infra);
		long tag = tag("kafka");
		List<Long> matching = new ArrayList<>();
		for (int n = 0; n < ItemFeed.PAGE_SIZE + 2; n++) {
			Instant at = NOW.minusSeconds(4L * n);
			matching.add(tagged(item(source, "카프카 컨슈머 " + n, null, at), tag));
			tagged(item(source, "카프카 프로듀서 " + n, null, at.minusSeconds(1)), tag);
			tagged(item(infraSource, "카프카 컨슈머 " + n, null, at.minusSeconds(2)), tag);
			item(source, "카프카 컨슈머 " + n, null, at.minusSeconds(3));
		}
		Optional<SearchTerms> search = SearchTerms.parse("카프카 컨슈머");

		FeedPage first = feed.page(new FeedQuery(search, Optional.of(backend), Optional.of(tag), Optional.empty()));
		Optional<FeedCursor> after = FeedCursor.parse(first.next().orElseThrow().token());
		FeedPage second = feed.page(new FeedQuery(search, Optional.of(backend), Optional.of(tag), after));

		assertThat(ids(first)).containsExactlyElementsOf(matching.subList(0, ItemFeed.PAGE_SIZE));
		assertThat(ids(second)).containsExactlyElementsOf(matching.subList(ItemFeed.PAGE_SIZE, matching.size()));
		assertThat(second.next()).isEmpty();
	}

	FeedPage search(String input) {
		return feed.page(new FeedQuery(SearchTerms.parse(input), Optional.empty(), Optional.empty(), Optional.empty()));
	}

	static List<Long> ids(FeedPage page) {
		return page.items().stream().map(ItemCard::id).toList();
	}

	long category(String name) {
		jdbc.sql("INSERT INTO category (name) VALUES (?)").param(name).update();
		return jdbc.sql("SELECT id FROM category WHERE name = ?").param(name).query(Long.class).single();
	}

	long tag(String name) {
		jdbc.sql("INSERT INTO tag (name) VALUES (?)").param(name).update();
		return jdbc.sql("SELECT id FROM tag WHERE name = ?").param(name).query(Long.class).single();
	}

	long tagged(long itemId, long tagId) {
		jdbc.sql("INSERT INTO item_tag (item_id, tag_id) VALUES (?, ?)").params(itemId, tagId).update();
		return itemId;
	}

	long source(String name, long categoryId) {
		String feedUrl = "https://example.com/" + name.hashCode() + "/feed";
		jdbc.sql("""
				INSERT INTO source (type, name, site_url, feed_url, category_id, next_fetch_at, consecutive_failures, created_at, updated_at)
				VALUES ('RSS', ?, 'https://example.com', ?, ?, ?, 0, ?, ?)""")
			.params(name, feedUrl, categoryId, utc(NOW), utc(NOW), utc(NOW))
			.update();
		return jdbc.sql("SELECT id FROM source WHERE feed_url = ?").param(feedUrl).query(Long.class).single();
	}

	long item(long sourceId, String title, String summary, Instant publishedAt) {
		String link = "https://example.com/posts/" + System.nanoTime();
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
