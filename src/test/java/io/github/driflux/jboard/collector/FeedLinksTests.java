package io.github.driflux.jboard.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class FeedLinksTests {

	static final URI PAGE = URI.create("https://blog.example.com/tech/");

	@Test
	void findsRssAndAtomAlternateLinksInOrder() {
		String html = """
				<html><head>
				<LINK REL="alternate" TYPE="application/rss+xml" HREF="/rss.xml" title="RSS">
				<link type='application/atom+xml; charset=utf-8' rel='alternate home' href='atom.xml'>
				<link rel=alternate type=application/rdf+xml href=https://feeds.example.net/index.rdf>
				</head></html>""";

		assertThat(FeedLinks.in(html, PAGE, 10)).containsExactly(URI.create("https://blog.example.com/rss.xml"),
				URI.create("https://blog.example.com/tech/atom.xml"), URI.create("https://feeds.example.net/index.rdf"));
	}

	@Test
	void ignoresNonFeedAndNonWebLinks() {
		String html = """
				<link rel="stylesheet" type="text/css" href="/style.css">
				<link rel="alternate" type="text/html" href="/en/">
				<link rel="canonical" type="application/rss+xml" href="/not-alternate.xml">
				<link rel="alternate" type="application/rss+xml" href="javascript:alert(1)">
				<link rel="alternate" type="application/rss+xml" href="">
				<link rel="alternate" type="application/rss+xml">""";

		assertThat(FeedLinks.in(html, PAGE, 10)).isEmpty();
	}

	@Test
	void decodesAmpersandsAndDropsDuplicates() {
		String html = """
				<link rel="alternate" type="application/rss+xml" href="/feed?a=1&amp;b=2">
				<link rel="alternate" type="application/rss+xml" href="https://blog.example.com/feed?a=1&b=2">""";

		assertThat(FeedLinks.in(html, PAGE, 10)).containsExactly(URI.create("https://blog.example.com/feed?a=1&b=2"));
	}

	@Test
	void ignoresLinksInsideCommentsAndKeepsQuotedClosingBrackets() {
		String html = """
				<!-- <link rel="alternate" type="application/rss+xml" href="/old-feed.xml"> -->
				<link rel="alternate" title="Posts > All" type="application/rss+xml" href="/feed.xml">
				<!-- unterminated comment <link rel="alternate" type="application/rss+xml" href="/never.xml">""";

		assertThat(FeedLinks.in(html, PAGE, 10)).containsExactly(URI.create("https://blog.example.com/feed.xml"));
	}

	@Test
	void ignoresLinkExamplesInsideScriptAndStyle() {
		String html = """
				<SCRIPT>const a = '<link rel="alternate" type="application/rss+xml" href="/a.xml">';</SCRIPT>
				<style>/* <link rel="alternate" type="application/rss+xml" href="/b.xml"> */</style>
				<link rel="alternate" type="application/rss+xml" href="/feed.xml">
				<script src="/app.js">""";

		assertThat(FeedLinks.in(html, PAGE, 1)).containsExactly(URI.create("https://blog.example.com/feed.xml"));
	}

	@Test
	void scriptEndsOnlyAtClosingScriptTag() {
		String html = """
				<script>const s = '</scripture><link rel=alternate type=application/rss+xml href=/fake>';</script>
				<link rel="alternate" type="application/rss+xml" href="/feed.xml">""";

		assertThat(FeedLinks.in(html, PAGE, 1)).containsExactly(URI.create("https://blog.example.com/feed.xml"));
	}

	@Test
	void ignoresLinkMarkupInsideQuotedAttributesOfOtherTags() {
		String html = """
				<div data-example="<link rel=alternate type=application/rss+xml href=/fake>"></div>
				<link rel="alternate" type="application/rss+xml" href="/real">""";

		assertThat(FeedLinks.in(html, PAGE, 1)).containsExactly(URI.create("https://blog.example.com/real"));
	}

	@Test
	void stopsScanningOnceLimitIsReached() {
		String html = """
				<link rel="alternate" type="application/rss+xml" href="/1.xml">
				<link rel="alternate" type="application/rss+xml" href="/2.xml">
				<link rel="alternate" type="application/rss+xml" href="/3.xml">""";

		assertThat(FeedLinks.in(html, PAGE, 2)).containsExactly(URI.create("https://blog.example.com/1.xml"),
				URI.create("https://blog.example.com/2.xml"));
	}

	@Test
	void scansHostileMarkupInLinearTime() {
		String html = "<link " + "a".repeat(2_000_000) + " " + "<link b c d ".repeat(200_000) + "<script>" + "</scrip".repeat(100_000)
				+ "<link x='" + "y".repeat(1_000_000);

		assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertThat(FeedLinks.in(html, PAGE, 3)).isEmpty());
	}

	@Test
	void skipsMalformedHref() {
		String html = "<link rel=\"alternate\" type=\"application/rss+xml\" href=\"http://exa mple.com/feed\">";

		assertThat(FeedLinks.in(html, PAGE, 10)).isEmpty();
	}

}
