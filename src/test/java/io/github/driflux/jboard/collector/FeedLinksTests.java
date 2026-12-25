package io.github.driflux.jboard.collector;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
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

		assertThat(FeedLinks.in(html, PAGE)).containsExactly(URI.create("https://blog.example.com/rss.xml"),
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

		assertThat(FeedLinks.in(html, PAGE)).isEmpty();
	}

	@Test
	void decodesAmpersandsAndDropsDuplicates() {
		String html = """
				<link rel="alternate" type="application/rss+xml" href="/feed?a=1&amp;b=2">
				<link rel="alternate" type="application/rss+xml" href="https://blog.example.com/feed?a=1&b=2">""";

		assertThat(FeedLinks.in(html, PAGE)).containsExactly(URI.create("https://blog.example.com/feed?a=1&b=2"));
	}

	@Test
	void skipsMalformedHref() {
		String html = "<link rel=\"alternate\" type=\"application/rss+xml\" href=\"http://exa mple.com/feed\">";

		assertThat(FeedLinks.in(html, PAGE)).isEmpty();
	}

}
