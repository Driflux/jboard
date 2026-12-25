package io.github.driflux.jboard.collector;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class PlainText {

	private static final Set<String> BLOCK_TAGS = Set.of("address", "article", "aside", "blockquote", "br", "dd", "div",
			"dl", "dt", "figcaption", "figure", "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "li", "ol",
			"p", "pre", "section", "table", "td", "th", "tr", "ul");

	private static final Set<String> RAW_TEXT_TAGS = Set.of("script", "style");

	private static final Map<String, String> NAMED_ENTITIES = Map.of("amp", "&", "lt", "<", "gt", ">", "quot", "\"",
			"apos", "'", "nbsp", " ");

	private static final int MAX_ENTITY_LENGTH = 10;

	private PlainText() {
	}

	static String fromHtml(String html, int maxLength) {
		return convert(html, maxLength, true);
	}

	static String fromText(String text, int maxLength) {
		return convert(text, maxLength, false);
	}

	static String truncate(String text, int maxLength) {
		if (text.length() <= maxLength) {
			return text;
		}
		int end = Character.isHighSurrogate(text.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
		return text.substring(0, end);
	}

	private static String convert(String input, int maxLength, boolean markup) {
		Output out = new Output();
		int i = 0;
		while (i < input.length() && out.length() < maxLength) {
			char c = input.charAt(i);
			if (markup && c == '<' && startsMarkup(input, i)) {
				i = skipMarkup(input, i, out);
			}
			else if (markup && c == '&') {
				i = appendEntity(input, i, out);
			}
			else {
				out.append(c);
				i++;
			}
		}
		return truncate(out.toString(), maxLength).stripTrailing();
	}

	private static boolean startsMarkup(String html, int at) {
		if (at + 1 >= html.length()) {
			return false;
		}
		char next = html.charAt(at + 1);
		return Character.isLetter(next) || next == '/' || next == '!' || next == '?';
	}

	private static int skipMarkup(String html, int start, Output out) {
		if (html.startsWith("<!--", start)) {
			int end = html.indexOf("-->", start + 4);
			return end < 0 ? html.length() : end + 3;
		}
		int end = tagEnd(html, start + 1);
		if (end < 0) {
			return html.length();
		}
		boolean closing = html.charAt(start + 1) == '/';
		String name = tagName(html, closing ? start + 2 : start + 1);
		if (BLOCK_TAGS.contains(name)) {
			out.space();
		}
		if (!closing && RAW_TEXT_TAGS.contains(name)) {
			return skipRawText(html, end + 1, name);
		}
		return end + 1;
	}

	private static int tagEnd(String html, int from) {
		char quote = 0;
		for (int i = from; i < html.length(); i++) {
			char c = html.charAt(i);
			if (quote != 0) {
				if (c == quote) {
					quote = 0;
				}
			}
			else if (c == '"' || c == '\'') {
				quote = c;
			}
			else if (c == '>') {
				return i;
			}
		}
		return -1;
	}

	private static String tagName(String html, int from) {
		int end = from;
		while (end < html.length() && Character.isLetterOrDigit(html.charAt(end))) {
			end++;
		}
		return html.substring(from, end).toLowerCase(Locale.ROOT);
	}

	private static int skipRawText(String html, int from, String name) {
		String closingTag = "</" + name;
		for (int i = html.indexOf('<', from); i >= 0; i = html.indexOf('<', i + 1)) {
			if (html.regionMatches(true, i, closingTag, 0, closingTag.length())) {
				int end = tagEnd(html, i + closingTag.length());
				return end < 0 ? html.length() : end + 1;
			}
		}
		return html.length();
	}

	private static int appendEntity(String text, int start, Output out) {
		int semicolon = -1;
		for (int i = start + 1; i < Math.min(text.length(), start + MAX_ENTITY_LENGTH + 1); i++) {
			if (text.charAt(i) == ';') {
				semicolon = i;
				break;
			}
		}
		String decoded = semicolon < 0 ? null
				: decode(text.substring(start + 1, semicolon));
		if (decoded == null) {
			out.append('&');
			return start + 1;
		}
		decoded.chars().forEach(c -> out.append((char) c));
		return semicolon + 1;
	}

	private static String decode(String name) {
		if (name.startsWith("#x") || name.startsWith("#X")) {
			return codePoint(name.substring(2), 16);
		}
		if (name.startsWith("#")) {
			return codePoint(name.substring(1), 10);
		}
		return NAMED_ENTITIES.get(name);
	}

	private static String codePoint(String digits, int radix) {
		if (digits.isEmpty() || !Character.isLetterOrDigit(digits.charAt(0))) {
			return null;
		}
		try {
			int codePoint = Integer.parseInt(digits, radix);
			return Character.isValidCodePoint(codePoint) ? Character.toString(codePoint) : null;
		}
		catch (NumberFormatException e) {
			return null;
		}
	}

	private static final class Output {

		private final StringBuilder text = new StringBuilder();

		private boolean pendingSpace;

		void append(char c) {
			if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
				space();
				return;
			}
			if (pendingSpace && !text.isEmpty()) {
				text.append(' ');
			}
			pendingSpace = false;
			text.append(c);
		}

		void space() {
			pendingSpace = true;
		}

		int length() {
			return text.length();
		}

		@Override
		public String toString() {
			return text.toString();
		}

	}

}
