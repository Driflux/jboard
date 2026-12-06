package io.github.driflux.jboard.collector;

import com.rometools.rome.feed.synd.SyndContent;
import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.io.FeedException;
import com.rometools.rome.io.SyndFeedInput;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.xml.sax.InputSource;

public class FeedParser {

	static final int MAX_URL_LENGTH = 2048;

	static final int MAX_TITLE_LENGTH = 500;

	static final int MAX_SUMMARY_LENGTH = 500;

	static final int MAX_AUTHOR_LENGTH = 255;

	private static final Set<String> HTML_TYPES = Set.of("html", "xhtml", "text/html", "application/xhtml+xml");

	private static final Set<String> LINK_SCHEMES = Set.of("http", "https");

	public List<ParsedEntry> parse(byte[] body, URI feedUrl) {
		SyndFeedInput input = new SyndFeedInput();
		input.setAllowDoctypes(false);
		SyndFeed feed;
		try {
			feed = input.build(new InputSource(new ByteArrayInputStream(body)));
		}
		catch (FeedException | IllegalArgumentException e) {
			throw new FeedParseException(e);
		}
		return feed.getEntries().stream().map(entry -> toEntry(entry, feedUrl)).flatMap(Optional::stream).toList();
	}

	private Optional<ParsedEntry> toEntry(SyndEntry entry, URI feedUrl) {
		Optional<String> resolved = absoluteLink(entry.getLink(), feedUrl);
		if (resolved.isEmpty()) {
			return Optional.empty();
		}
		String link = resolved.get();
		String uri = blankToNull(entry.getUri());
		String guid = uri == null || uri.equals(blankToNull(entry.getLink())) ? link : uri;
		if (link.length() > MAX_URL_LENGTH || guid.length() > MAX_URL_LENGTH) {
			return Optional.empty();
		}
		String title = title(entry);
		return Optional.of(new ParsedEntry(guid, link, title.isEmpty() ? PlainText.truncate(link, MAX_TITLE_LENGTH) : title,
				summary(entry), author(entry), publishedAt(entry)));
	}

	private static Optional<String> absoluteLink(String rawLink, URI feedUrl) {
		String link = blankToNull(rawLink);
		if (link == null) {
			return Optional.empty();
		}
		try {
			URI resolved = RelativeUri.resolve(feedUrl, URI.create(link));
			String scheme = resolved.getScheme();
			boolean web = scheme != null && LINK_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT)) && resolved.getHost() != null;
			return web ? Optional.of(resolved.toString()) : Optional.empty();
		}
		catch (IllegalArgumentException e) {
			return Optional.empty();
		}
	}

	private static String title(SyndEntry entry) {
		SyndContent title = entry.getTitleEx();
		if (title == null || title.getValue() == null) {
			return "";
		}
		boolean html = title.getType() != null && HTML_TYPES.contains(title.getType().toLowerCase(Locale.ROOT));
		return html ? PlainText.fromHtml(title.getValue(), MAX_TITLE_LENGTH) : PlainText.fromText(title.getValue(), MAX_TITLE_LENGTH);
	}

	private String summary(SyndEntry entry) {
		Optional<SyndContent> content = Optional.ofNullable(entry.getDescription())
			.filter(description -> description.getValue() != null)
			.or(() -> entry.getContents().stream().filter(c -> c.getValue() != null).findFirst());
		return content.map(c -> blankToNull(plainText(c, MAX_SUMMARY_LENGTH))).orElse(null);
	}

	private static String plainText(SyndContent content, int maxLength) {
		boolean plain = "text".equalsIgnoreCase(content.getType());
		return plain ? PlainText.fromText(content.getValue(), maxLength) : PlainText.fromHtml(content.getValue(), maxLength);
	}

	private String author(SyndEntry entry) {
		String author = blankToNull(entry.getAuthor());
		return author == null ? null : PlainText.truncate(author, MAX_AUTHOR_LENGTH);
	}

	private Instant publishedAt(SyndEntry entry) {
		return Optional.ofNullable(entry.getPublishedDate())
			.or(() -> Optional.ofNullable(entry.getUpdatedDate()))
			.map(Date::toInstant)
			.orElse(null);
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

}
