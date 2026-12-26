package io.github.driflux.jboard.reader;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class FeedCursorTests {

	@Test
	void tokenRoundTripsWithMicrosecondPrecision() {
		FeedCursor cursor = new FeedCursor(Instant.parse("2026-12-20T12:00:00.123456Z"), 42);

		assertThat(FeedCursor.parse(cursor.token())).contains(cursor);
	}

	@Test
	void rejectsMalformedTokens() {
		assertThat(FeedCursor.parse(null)).isEmpty();
		assertThat(FeedCursor.parse("")).isEmpty();
		assertThat(FeedCursor.parse("abc_1")).isEmpty();
		assertThat(FeedCursor.parse("1_2_3")).isEmpty();
		assertThat(FeedCursor.parse("99999999999999999999_1")).isEmpty();
	}

}
