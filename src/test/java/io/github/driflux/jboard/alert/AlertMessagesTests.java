package io.github.driflux.jboard.alert;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.driflux.jboard.alert.AlertMessages.Batch;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class AlertMessagesTests {

	@Test
	void itemsAreSplitIntoMessagesWithinTheLimitEachStartingWithTheHeader() {
		List<Integer> items = IntStream.rangeClosed(1, 50).boxed().toList();

		List<Batch<Integer>> batches = AlertMessages.batches("[jboard] 머리말", items, item -> "- " + item + " " + "가".repeat(95));

		assertThat(batches).hasSizeGreaterThan(1).allSatisfy(batch -> {
			assertThat(batch.text()).startsWith("[jboard] 머리말\n- ");
			assertThat(batch.text().length()).isLessThanOrEqualTo(2000);
			assertThat(batch.text().lines().skip(1)).hasSameSizeAs(batch.items());
		});
		assertThat(batches.stream().flatMap(batch -> batch.items().stream())).containsExactlyElementsOf(items);
	}

	@Test
	void lineLongerThanTheLimitIsCutToFitWithTheHeader() {
		List<Batch<String>> batches = AlertMessages.batches("[jboard] 머리말", List.of("a", "b"), item -> "x".repeat(4000));

		assertThat(batches).hasSize(2).allSatisfy(batch -> assertThat(batch.text()).hasSize(2000));
	}

	@Test
	void cutDoesNotSplitASurrogatePair() {
		assertThat(AlertMessages.cut("ab" + Character.toString(0x1F600), 3)).isEqualTo("ab");
	}

	@Test
	void noItemsMeansNoMessage() {
		assertThat(AlertMessages.batches("[jboard] 머리말", List.of(), Object::toString)).isEmpty();
	}

}
