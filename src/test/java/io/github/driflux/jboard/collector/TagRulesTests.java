package io.github.driflux.jboard.collector;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.driflux.jboard.collector.TagRules.Rule;
import java.util.List;
import org.junit.jupiter.api.Test;

class TagRulesTests {

	TagRules rules = new TagRules(List.of(new Rule("Kafka", 1), new Rule("쿠버네티스", 2), new Rule("k8s", 2), new Rule("redis", 3)));

	@Test
	void matchesKeywordsIgnoringCase() {
		assertThat(rules.tagIdsFor("KAFKA Streams 운영기")).containsExactly(1L);
		assertThat(rules.tagIdsFor("쿠버네티스(K8S) 업그레이드")).containsExactly(2L);
	}

	@Test
	void returnsNothingWhenNoKeywordAppears() {
		assertThat(rules.tagIdsFor("PostgreSQL 튜닝")).isEmpty();
	}

}
