package io.github.driflux.jboard.admin;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public record SourceForm(String name, String siteUrl, String feedUrl, String category) {

	static final int MAX_NAME_LENGTH = 200;

	static final int MAX_FEED_URL_LENGTH = 768;

	static final int MAX_SITE_URL_LENGTH = 2048;

	static final int MAX_CATEGORY_LENGTH = 100;

	private static final Set<String> WEB_SCHEMES = Set.of("http", "https");

	public SourceForm {
		name = strip(name);
		siteUrl = strip(siteUrl);
		feedUrl = strip(feedUrl);
		category = strip(category);
	}

	public static SourceForm empty() {
		return new SourceForm("", "", "", "");
	}

	Map<String, String> errors() {
		Map<String, String> errors = new LinkedHashMap<>();
		if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
			errors.put("name", "이름을 1~" + MAX_NAME_LENGTH + "자로 입력하세요.");
		}
		if (!isWebUrl(siteUrl, MAX_SITE_URL_LENGTH)) {
			errors.put("siteUrl", "사이트 주소는 http 또는 https로 시작하는 전체 주소여야 합니다.");
		}
		if (!isWebUrl(feedUrl, MAX_FEED_URL_LENGTH)) {
			errors.put("feedUrl", "피드 주소는 http 또는 https로 시작하는 " + MAX_FEED_URL_LENGTH + "자 이하의 전체 주소여야 합니다.");
		}
		if (category.isEmpty() || category.length() > MAX_CATEGORY_LENGTH) {
			errors.put("category", "카테고리를 1~" + MAX_CATEGORY_LENGTH + "자로 입력하세요.");
		}
		return errors;
	}

	private static boolean isWebUrl(String value, int maxLength) {
		if (value.isEmpty() || value.length() > maxLength) {
			return false;
		}
		try {
			URI uri = new URI(value);
			return uri.getScheme() != null && WEB_SCHEMES.contains(uri.getScheme().toLowerCase(Locale.ROOT))
					&& uri.getHost() != null && uri.getRawUserInfo() == null;
		}
		catch (URISyntaxException e) {
			return false;
		}
	}

	private static String strip(String value) {
		return value == null ? "" : value.strip();
	}

}
