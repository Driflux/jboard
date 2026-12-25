package io.github.driflux.jboard.collector;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

record TagRules(List<Rule> rules) {

	record Rule(String keyword, long tagId) {
	}

	Set<Long> tagIdsFor(String title) {
		String normalized = title.toLowerCase(Locale.ROOT);
		return rules.stream()
			.filter(rule -> normalized.contains(rule.keyword().toLowerCase(Locale.ROOT)))
			.map(Rule::tagId)
			.collect(Collectors.toUnmodifiableSet());
	}

}
