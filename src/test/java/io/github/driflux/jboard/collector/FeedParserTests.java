package io.github.driflux.jboard.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeedParserTests {

	static final URI BASE = URI.create("https://example.com/blog/feed.xml");

	FeedParser parser = new FeedParser();

	@Test
	void parsesGithubReleasesAtom() throws IOException {
		List<ParsedEntry> entries = parser.parse(fixture("github-releases.atom"), BASE);

		assertThat(entries).hasSize(2);
		ParsedEntry first = entries.getFirst();
		assertThat(first.guid()).isEqualTo("tag:github.com,2008:Repository/6296790/v4.2.0");
		assertThat(first.link()).isEqualTo("https://github.com/spring-projects/spring-boot/releases/tag/v4.2.0");
		assertThat(first.title()).isEqualTo("v4.2.0");
		assertThat(first.author()).isEqualTo("spring-builds");
		assertThat(first.publishedAt()).isEqualTo(Instant.parse("2026-11-25T07:37:06Z"));
		assertThat(first.summary()).startsWith("⭐ New Features Refine forwarded header support #52800")
			.doesNotContain("<", "&lt;", "&quot;");
	}

	@Test
	void parsesWordpressRss2() throws IOException {
		List<ParsedEntry> entries = parser.parse(fixture("aws-architecture-blog.rss"), BASE);

		assertThat(entries).hasSize(2);
		ParsedEntry first = entries.getFirst();
		assertThat(first.guid()).isEqualTo("5b03aa6a8c737324eeee9c9c1c0fa27b1753a9d9");
		assertThat(first.link())
			.isEqualTo("https://aws.amazon.com/blogs/architecture/how-bee-implemented-zero-operator-access-for-personal-ai-on-aws/");
		assertThat(first.title()).isEqualTo("How Bee implemented Zero Operator Access for personal AI on AWS");
		assertThat(first.author()).isEqualTo("Gopinath Jagadesan");
		assertThat(first.publishedAt()).isEqualTo(Instant.parse("2026-11-20T18:49:05Z"));
		assertThat(first.summary()).startsWith("Bee, an Amazon company, built a personal AI wearable").hasSizeLessThanOrEqualTo(500);
	}

	@Test
	void parsesRss1Rdf() throws IOException {
		List<ParsedEntry> entries = parser.parse(fixture("debian-news.rdf"), BASE);

		assertThat(entries).hasSize(2);
		ParsedEntry first = entries.getFirst();
		assertThat(first.link()).isEqualTo("https://www.debian.org/News/2026/20261121");
		assertThat(first.guid()).isEqualTo("https://www.debian.org/News/2026/20261121");
		assertThat(first.title()).isEqualTo("Updated Debian 13: 13.8 released");
		assertThat(first.summary()).contains("Debian 13 (codename trixie)").doesNotContain("<q>");
		assertThat(first.publishedAt()).isNotNull();
	}

	@Test
	void parsesRss091() {
		String rss = """
				<?xml version="1.0"?>
				<rss version="0.91"><channel><title>Old</title><link>https://old.example.com/</link><description>d</description>
				<item><title>First</title><link>https://old.example.com/1</link><description>One</description></item>
				</channel></rss>
				""";

		assertThat(parser.parse(bytes(rss), BASE))
			.containsExactly(new ParsedEntry("https://old.example.com/1", "https://old.example.com/1", "First", "One", null, null));
	}

	@Test
	void usesLinkAsGuidAndSkipsEntriesWithoutLink() {
		String rss = rss2("""
				<item><title>No guid</title><link>https://example.com/a</link></item>
				<item><title>No link</title><guid isPermaLink="false">only-guid</guid></item>
				""");

		List<ParsedEntry> entries = parser.parse(bytes(rss), BASE);

		assertThat(entries).extracting(ParsedEntry::guid, ParsedEntry::link)
			.containsExactly(org.assertj.core.groups.Tuple.tuple("https://example.com/a", "https://example.com/a"));
	}

	@Test
	void summaryIsPlainTextOfAtMost500Characters() {
		String longHtml = "&lt;p&gt;Tom &amp;amp; &lt;b&gt;Jer&lt;/b&gt;ry&lt;/p&gt;&lt;script&gt;alert(1)&lt;/script&gt; &amp;#xD55C;&amp;#44544; " + "word ".repeat(200);
		String rss = rss2("<item><title>T</title><link>https://example.com/a</link><description>" + longHtml + "</description></item>");

		String summary = parser.parse(bytes(rss), BASE).getFirst().summary();

		assertThat(summary).startsWith("Tom & Jerry 한글 word word").endsWith("word").doesNotContain("alert", "<")
			.hasSizeBetween(495, 500);
	}

	@Test
	void resolvesRelativeLinksAgainstFeedUrlAndSkipsNonWebLinks() {
		String rss = rss2("""
				<item><title>Relative</title><link>/posts/1</link></item>
				<item><title>Script</title><link>javascript:alert(1)</link></item>
				<item><title>Mail</title><link>mailto:a@example.com</link></item>
				<item><title>Query</title><link>?article=2</link></item>
				<item><title>Fragment</title><link>?article=3#section</link></item>
				""");

		assertThat(parser.parse(bytes(rss), BASE)).extracting(ParsedEntry::link)
			.containsExactly("https://example.com/posts/1", "https://example.com/blog/feed.xml?article=2",
					"https://example.com/blog/feed.xml?article=3#section");
		assertThat(parser.parse(bytes(rss), BASE).getFirst().guid()).isEqualTo("https://example.com/posts/1");
	}

	@Test
	void keepsAngleBracketsInPlainTitlesAndAtomTextSummaries() {
		String atom = """
				<?xml version="1.0" encoding="UTF-8"?>
				<feed xmlns="http://www.w3.org/2005/Atom"><id>urn:f</id><title>f</title><updated>2026-12-01T00:00:00Z</updated>
				<entry><id>urn:1</id><title>Use List&lt;String&gt; &amp;amp; Map</title><link href="https://example.com/1"/>
				<updated>2026-12-01T00:00:00Z</updated><summary type="text">1 &lt; 2 and &lt;b&gt; stays</summary></entry>
				</feed>
				""";

		ParsedEntry entry = parser.parse(bytes(atom), BASE).getFirst();

		assertThat(entry.title()).isEqualTo("Use List<String> &amp; Map");
		assertThat(entry.summary()).isEqualTo("1 < 2 and <b> stays");
	}

	@Test
	void ignoresGreaterThanInsideQuotedAttributes() {
		String rss = rss2("<item><title>T</title><link>https://example.com/a</link><description>"
				+ "&lt;a title=\"1 &amp;gt; 0\" href=\"x\"&gt;link&lt;/a&gt; text</description></item>");

		assertThat(parser.parse(bytes(rss), BASE).getFirst().summary()).isEqualTo("link text");
	}

	@Test
	void handlesHostileMarkupInLinearTime() {
		String hostile = "<script".repeat(200_000) + "&".repeat(200_000) + "<a title=\"".repeat(100_000) + "<!--".repeat(100_000);

		long started = System.nanoTime();
		PlainText.fromHtml(hostile, FeedParser.MAX_SUMMARY_LENGTH);
		PlainText.fromHtml("<b>".repeat(500_000), FeedParser.MAX_SUMMARY_LENGTH);

		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
	}

	@Test
	void rejectsDoctypeAndExternalEntities() {
		String xxe = """
				<?xml version="1.0"?>
				<!DOCTYPE rss [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
				<rss version="2.0"><channel><title>x</title><link>https://example.com/</link><description>d</description>
				<item><title>&xxe;</title><link>https://example.com/a</link></item></channel></rss>
				""";

		assertThatThrownBy(() -> parser.parse(bytes(xxe), BASE)).isInstanceOf(FeedParseException.class);
	}

	@Test
	void rejectsMalformedXml() {
		assertThatThrownBy(() -> parser.parse(bytes("<rss><channel>"), BASE)).isInstanceOf(FeedParseException.class);
		assertThatThrownBy(() -> parser.parse(bytes("<html><body>not a feed</body></html>"), BASE)).isInstanceOf(FeedParseException.class);
	}

	static String rss2(String items) {
		return """
				<?xml version="1.0" encoding="UTF-8"?>
				<rss version="2.0"><channel><title>Example</title><link>https://example.com/</link><description>d</description>
				%s
				</channel></rss>
				""".formatted(items);
	}

	static byte[] bytes(String xml) {
		return xml.getBytes(StandardCharsets.UTF_8);
	}

	static byte[] fixture(String name) throws IOException {
		try (InputStream in = FeedParserTests.class.getResourceAsStream("/feeds/" + name)) {
			return in.readAllBytes();
		}
	}

}
