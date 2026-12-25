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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class FeedLinks {

	private static final Pattern LINK_TAG = Pattern.compile("<link\\b[^>]*>", Pattern.CASE_INSENSITIVE);

	private static final Pattern ATTRIBUTE = Pattern
		.compile("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))");

	private static final Set<String> FEED_TYPES = Set.of("application/rss+xml", "application/atom+xml",
			"application/rdf+xml");

	private static final Set<String> WEB_SCHEMES = Set.of("http", "https");

	private FeedLinks() {
	}

	static List<URI> in(String html, URI page) {
		Set<URI> feeds = new LinkedHashSet<>();
		Matcher tags = LINK_TAG.matcher(html);
		while (tags.find()) {
			Map<String, String> attributes = attributes(tags.group());
			if (isFeedLink(attributes)) {
				resolve(page, attributes.get("href")).ifPresent(feeds::add);
			}
		}
		return List.copyOf(feeds);
	}

	private static Map<String, String> attributes(String tag) {
		Map<String, String> attributes = new HashMap<>();
		Matcher matcher = ATTRIBUTE.matcher(tag);
		while (matcher.find()) {
			String value = matcher.group(2) != null ? matcher.group(2)
					: matcher.group(3) != null ? matcher.group(3) : matcher.group(4);
			attributes.putIfAbsent(matcher.group(1).toLowerCase(Locale.ROOT), value.replace("&amp;", "&").strip());
		}
		return attributes;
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
