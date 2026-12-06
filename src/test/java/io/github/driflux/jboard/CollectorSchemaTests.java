package io.github.driflux.jboard;

import static io.github.driflux.jboard.item.QItem.item;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.querydsl.jpa.impl.JPAQueryFactory;
import io.github.driflux.jboard.item.Item;
import io.github.driflux.jboard.item.Sha256;
import io.github.driflux.jboard.source.Category;
import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.source.SourceType;
import io.github.driflux.jboard.tag.Tag;
import io.github.driflux.jboard.tag.TagRule;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class CollectorSchemaTests {

	static final Instant NOW = Instant.parse("2026-12-07T00:00:00.123456Z");

	@Autowired
	EntityManager entityManager;

	@Autowired
	JPAQueryFactory queryFactory;

	Category category;

	Source source;

	@BeforeEach
	void setUp() {
		category = new Category("backend");
		source = rssSource("https://example.com/feed.xml");
		entityManager.persist(category);
		entityManager.persist(source);
	}

	@Test
	void storedItemIsFoundByHashWithItsTags() {
		Tag tag = new Tag("kafka");
		entityManager.persist(tag);
		entityManager.persist(new TagRule("kafka", tag));
		Item stored = new Item(source, "urn:post:1", "https://example.com/posts/1", "Kafka 운영기", "요약", "작성자",
				NOW.minus(1, ChronoUnit.DAYS), NOW);
		stored.addTag(tag);
		entityManager.persist(stored);
		entityManager.flush();
		entityManager.clear();

		Item found = queryFactory.selectFrom(item)
			.where(item.source.id.eq(source.getId()), item.guidHash.eq(Sha256.hex("urn:post:1")))
			.fetchOne();

		assertThat(found).isNotNull();
		assertThat(found.getLink()).isEqualTo("https://example.com/posts/1");
		assertThat(found.getCollectedAt()).isEqualTo(NOW);
		assertThat(found.getTags()).extracting(Tag::getName).containsExactly("kafka");
	}

	@Test
	void instantIsStoredAsUtcWallClock() {
		entityManager.persist(newItem(source, "urn:post:1", "https://example.com/posts/1"));
		entityManager.flush();

		Object stored = entityManager
			.createNativeQuery("SELECT DATE_FORMAT(collected_at, '%Y-%m-%d %H:%i:%s.%f') FROM item WHERE guid = 'urn:post:1'")
			.getSingleResult();

		assertThat(stored).isEqualTo("2026-12-07 00:00:00.123456");
	}

	@Test
	void linkHashMatchesMysqlSha2() {
		entityManager.persist(newItem(source, "urn:post:1", "https://example.com/posts/1"));
		entityManager.flush();

		Object mysqlHash = entityManager.createNativeQuery("SELECT SHA2(link, 256) FROM item WHERE guid = 'urn:post:1'")
			.getSingleResult();
		String storedHash = queryFactory.select(item.linkHash).from(item).fetchOne();

		assertThat(storedHash).isEqualTo(mysqlHash);
	}

	@Test
	void sameGuidInSameSourceIsRejected() {
		entityManager.persist(newItem(source, "urn:post:1", "https://example.com/posts/1"));
		entityManager.flush();

		assertThatThrownBy(() -> entityManager.persist(newItem(source, "urn:post:1", "https://example.com/posts/1-moved"))).isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void sameLinkInAnotherSourceIsRejected() {
		Source other = rssSource("https://other.example.com/feed.xml");
		entityManager.persist(other);
		entityManager.persist(newItem(source, "urn:post:1", "https://example.com/posts/1"));
		entityManager.flush();

		assertThatThrownBy(() -> entityManager.persist(newItem(other, "urn:other:1", "https://example.com/posts/1"))).isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void sameGuidInAnotherSourceIsAccepted() {
		Source other = rssSource("https://other.example.com/feed.xml");
		entityManager.persist(other);
		entityManager.persist(newItem(source, "1", "https://example.com/posts/1"));
		entityManager.persist(newItem(other, "1", "https://other.example.com/posts/1"));
		entityManager.flush();

		assertThat(queryFactory.selectFrom(item).where(item.guid.eq("1")).fetch()).hasSize(2);
	}

	@Test
	void duplicateFeedUrlIsRejected() {
		assertThatThrownBy(() -> entityManager.persist(rssSource("https://example.com/feed.xml"))).isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void feedUrlsDifferingOnlyInCaseAreDistinct() {
		entityManager.persist(rssSource("https://example.com/Feed.xml"));
		entityManager.flush();

		assertThat(entityManager.createNativeQuery("SELECT COUNT(*) FROM source").getSingleResult()).isEqualTo(2L);
	}

	@Test
	void keywordsDifferingOnlyInCaseAreRejectedButAccentsAreDistinct() {
		Tag tag = new Tag("coffee");
		entityManager.persist(tag);
		entityManager.persist(new TagRule("cafe", tag));
		entityManager.persist(new TagRule("café", tag));

		assertThatThrownBy(() -> entityManager.persist(new TagRule("CAFE", tag)))
			.isInstanceOf(ConstraintViolationException.class);
	}

	Source rssSource(String feedUrl) {
		return new Source(SourceType.RSS, "Example", "https://example.com", feedUrl, category, NOW);
	}

	Item newItem(Source owner, String guid, String link) {
		return new Item(owner, guid, link, "제목", null, null, null, NOW);
	}

}
