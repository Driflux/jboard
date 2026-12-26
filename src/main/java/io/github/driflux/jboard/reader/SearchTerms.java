package io.github.driflux.jboard.reader;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

public record SearchTerms(List<String> terms) {

	static final int MAX_INPUT_LENGTH = 100;

	static final int MAX_TERMS = 10;

	static final int MIN_TERM_LENGTH = 2;

	private static final String BOOLEAN_OPERATORS = "+-<>()~*\"@";

	public SearchTerms {
		terms = List.copyOf(terms);
	}

	public static Optional<SearchTerms> parse(String input) {
		if (input == null) {
			return Optional.empty();
		}
		List<String> terms = Arrays.stream(withoutOperators(bounded(input)).split("(?U)\\s+"))
			.filter(term -> term.codePointCount(0, term.length()) >= MIN_TERM_LENGTH)
			.distinct()
			.limit(MAX_TERMS)
			.toList();
		return terms.isEmpty() ? Optional.empty() : Optional.of(new SearchTerms(terms));
	}

	public static String bounded(String input) {
		return input.codePoints()
			.limit(MAX_INPUT_LENGTH)
			.collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
			.toString();
	}

	private static String withoutOperators(String input) {
		return input.codePoints()
			.map(c -> BOOLEAN_OPERATORS.indexOf(c) >= 0 ? ' ' : c)
			.collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
			.toString();
	}

	String booleanQuery() {
		return terms.stream().map(term -> "+\"" + term + "\"").collect(Collectors.joining(" "));
	}

}
