package io.github.driflux.jboard.reader;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SearchTermsTests {

	@Test
	void quotesEachTermAsRequiredPhrase() {
		assertThat(SearchTerms.parse("  카프카   컨슈머 ").orElseThrow().booleanQuery()).isEqualTo("+\"카프카\" +\"컨슈머\"");
	}

	@Test
	void splitsOnUnicodeWhitespace() {
		String ideographicSpace = String.valueOf((char) 0x3000);
		assertThat(SearchTerms.parse("카프카" + ideographicSpace + "컨슈머").orElseThrow().booleanQuery())
			.isEqualTo("+\"카프카\" +\"컨슈머\"");
	}

	@Test
	void dropsBooleanOperatorsAndQuotes() {
		assertThat(SearchTerms.parse("+ab\"cd -(ef*gh) ~@ <>").orElseThrow().terms()).containsExactly("ab", "cd", "ef", "gh");
		assertThat(SearchTerms.parse("+\"쿠버\"네티스").orElseThrow().terms()).containsExactly("쿠버", "네티스");
	}

	@Test
	void ignoresTermsShorterThanTwoCharacters() {
		assertThat(SearchTerms.parse("C 언어 a")).hasValueSatisfying(terms -> assertThat(terms.terms()).containsExactly("언어"));
		assertThat(SearchTerms.parse("가 b")).isEmpty();
		assertThat(SearchTerms.parse("   ")).isEmpty();
		assertThat(SearchTerms.parse(null)).isEmpty();
	}

	@Test
	void boundsInputLengthAndTermCount() {
		assertThat(SearchTerms.parse("가".repeat(300)).orElseThrow().terms().getFirst()).hasSize(SearchTerms.MAX_INPUT_LENGTH);
		assertThat(SearchTerms.parse("가".repeat(99) + "😀😀").orElseThrow().terms().getFirst()).isEqualTo("가".repeat(99) + "😀");
		assertThat(SearchTerms.parse("aa bb cc dd ee ff gg hh ii jj kk ll").orElseThrow().terms()).hasSize(SearchTerms.MAX_TERMS);
	}

	@Test
	void dropsRepeatedTerms() {
		assertThat(SearchTerms.parse("카프카 카프카").orElseThrow().terms()).containsExactly("카프카");
	}

}
