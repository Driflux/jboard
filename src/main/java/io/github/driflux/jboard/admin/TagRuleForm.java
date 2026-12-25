package io.github.driflux.jboard.admin;

import java.util.LinkedHashMap;
import java.util.Map;

public record TagRuleForm(String keyword, String tag) {

	static final int MAX_LENGTH = 100;

	public TagRuleForm {
		keyword = keyword == null ? "" : keyword.strip();
		tag = tag == null ? "" : tag.strip();
	}

	public static TagRuleForm empty() {
		return new TagRuleForm("", "");
	}

	Map<String, String> errors() {
		Map<String, String> errors = new LinkedHashMap<>();
		if (keyword.isEmpty() || keyword.length() > MAX_LENGTH) {
			errors.put("keyword", "키워드를 1~" + MAX_LENGTH + "자로 입력하세요.");
		}
		if (tag.isEmpty() || tag.length() > MAX_LENGTH) {
			errors.put("tag", "태그를 1~" + MAX_LENGTH + "자로 입력하세요.");
		}
		return errors;
	}

}
