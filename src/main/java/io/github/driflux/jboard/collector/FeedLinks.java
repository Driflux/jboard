package io.github.driflux.jboard.collector;

import java.net.URI;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

final class FeedLinks {

	private static final Set<String> FEED_TYPES = Set.of("application/rss+xml", "application/atom+xml",
			"application/rdf+xml");

	private static final Set<String> WEB_SCHEMES = Set.of("http", "https");

	private final String html;

	private int position;

	private FeedLinks(String html) {
		this.html = html;
	}

	static List<URI> in(String html, URI page, int limit) {
		return new FeedLinks(html).scan(page, limit);
	}

	private List<URI> scan(URI page, int limit) {
		Set<URI> feeds = new LinkedHashSet<>();
		while (feeds.size() < limit) {
			int tagStart = html.indexOf('<', position);
			if (tagStart < 0) {
				break;
			}
			if (html.startsWith("<!--", tagStart)) {
				int commentEnd = html.indexOf("-->", tagStart + 4);
				position = commentEnd < 0 ? html.length() : commentEnd + 3;
			}
			else if (isTag(tagStart, "script") || isTag(tagStart, "style")) {
				String closing = isTag(tagStart, "script") ? "</script" : "</style";
				int rawTextEnd = closingTag(closing, tagStart + 1);
				position = rawTextEnd < 0 ? html.length() : rawTextEnd + closing.length();
			}
			else if (isTag(tagStart, "link")) {
				position = tagStart + 5;
				Map<String, String> attributes = attributes();
				if (isFeedLink(attributes)) {
					resolve(page, attributes.get("href")).ifPresent(feeds::add);
				}
			}
			else if (opensTag(tagStart)) {
				position = tagStart + 1;
				attributes();
			}
			else {
				position = tagStart + 1;
			}
		}
		return List.copyOf(feeds);
	}

	private boolean isTag(int tagStart, String name) {
		return html.regionMatches(true, tagStart + 1, name, 0, name.length()) && endsTagName(tagStart + 1 + name.length());
	}

	private boolean endsTagName(int index) {
		return index == html.length() || isSpace(html.charAt(index)) || html.charAt(index) == '/' || html.charAt(index) == '>';
	}

	private boolean opensTag(int tagStart) {
		int nameStart = tagStart + 1 < html.length() && html.charAt(tagStart + 1) == '/' ? tagStart + 2 : tagStart + 1;
		return nameStart < html.length() && isAsciiLetter(html.charAt(nameStart));
	}

	private int closingTag(String closing, int from) {
		int index = indexOfIgnoringCase(closing, from);
		while (index >= 0 && !endsTagName(index + closing.length())) {
			index = indexOfIgnoringCase(closing, index + 1);
		}
		return index;
	}

	private int indexOfIgnoringCase(String needle, int from) {
		for (int i = from; i <= html.length() - needle.length(); i++) {
			if (html.regionMatches(true, i, needle, 0, needle.length())) {
				return i;
			}
		}
		return -1;
	}

	private Map<String, String> attributes() {
		Map<String, String> attributes = new HashMap<>();
		while (position < html.length()) {
			skipSpacesAndSlashes();
			if (position >= html.length() || html.charAt(position) == '>') {
				position++;
				break;
			}
			int nameStart = position;
			while (position < html.length() && !isSpace(html.charAt(position)) && "=>/".indexOf(html.charAt(position)) < 0) {
				position++;
			}
			if (position == nameStart) {
				position++;
				continue;
			}
			String name = html.substring(nameStart, position).toLowerCase(Locale.ROOT);
			skipSpaces();
			String value = "";
			if (position < html.length() && html.charAt(position) == '=') {
				position++;
				skipSpaces();
				value = value();
			}
			attributes.putIfAbsent(name, value.replace("&amp;", "&").strip());
		}
		return attributes;
	}

	private String value() {
		if (position >= html.length()) {
			return "";
		}
		char quote = html.charAt(position);
		if (quote == '"' || quote == '\'') {
			int end = html.indexOf(quote, position + 1);
			int valueEnd = end < 0 ? html.length() : end;
			String value = html.substring(position + 1, valueEnd);
			position = Math.min(html.length(), valueEnd + 1);
			return value;
		}
		int start = position;
		while (position < html.length() && !isSpace(html.charAt(position)) && html.charAt(position) != '>') {
			position++;
		}
		return html.substring(start, position);
	}

	private void skipSpaces() {
		while (position < html.length() && isSpace(html.charAt(position))) {
			position++;
		}
	}

	private void skipSpacesAndSlashes() {
		while (position < html.length() && (isSpace(html.charAt(position)) || html.charAt(position) == '/')) {
			position++;
		}
	}

	private static boolean isAsciiLetter(char c) {
		return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
	}

	private static boolean isSpace(char c) {
		return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
	}

	private static boolean isFeedLink(Map<String, String> attributes) {
		String rel = attributes.getOrDefault("rel", "");
		String type = attributes.getOrDefault("type", "").split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
		return Arrays.stream(rel.toLowerCase(Locale.ROOT).split("\\s+")).anyMatch("alternate"::equals)
				&& FEED_TYPES.contains(type) && !attributes.getOrDefault("href", "").isEmpty();
	}

	private static Optional<URI> resolve(URI page, String href) {
		try {
			URI resolved = RelativeUri.resolve(page, URI.create(href));
			String scheme = resolved.getScheme();
			boolean web = scheme != null && WEB_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT)) && resolved.getHost() != null;
			return web ? Optional.of(resolved) : Optional.empty();
		}
		catch (IllegalArgumentException e) {
			return Optional.empty();
		}
	}

}
