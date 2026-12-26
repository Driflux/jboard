package io.github.driflux.jboard.reader;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

public record FeedCursor(Instant listedAt, long id) {

	public static Optional<FeedCursor> parse(String token) {
		if (token == null) {
			return Optional.empty();
		}
		String[] parts = token.split("_", -1);
		if (parts.length != 2) {
			return Optional.empty();
		}
		try {
			Instant listedAt = Instant.EPOCH.plus(Long.parseLong(parts[0]), ChronoUnit.MICROS);
			return Optional.of(new FeedCursor(listedAt, Long.parseLong(parts[1])));
		}
		catch (NumberFormatException | ArithmeticException | DateTimeException e) {
			return Optional.empty();
		}
	}

	public String token() {
		return ChronoUnit.MICROS.between(Instant.EPOCH, listedAt) + "_" + id;
	}

}
