package io.github.driflux.jboard.alert;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

final class AlertMessages {

	static final int MAX_LENGTH = 2000;

	record Batch<T>(String text, List<T> items) {
	}

	private AlertMessages() {
	}

	static <T> List<Batch<T>> batches(String header, List<T> items, Function<T, String> line) {
		List<Batch<T>> batches = new ArrayList<>();
		StringBuilder text = new StringBuilder(header);
		List<T> batch = new ArrayList<>();
		for (T item : items) {
			String next = cut("\n" + line.apply(item), MAX_LENGTH - header.length());
			if (!batch.isEmpty() && text.length() + next.length() > MAX_LENGTH) {
				batches.add(new Batch<>(text.toString(), List.copyOf(batch)));
				text = new StringBuilder(header);
				batch.clear();
			}
			text.append(next);
			batch.add(item);
		}
		if (!batch.isEmpty()) {
			batches.add(new Batch<>(text.toString(), List.copyOf(batch)));
		}
		return batches;
	}

	static String cut(String text, int maxLength) {
		if (text.length() <= maxLength) {
			return text;
		}
		int end = Character.isHighSurrogate(text.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
		return text.substring(0, end);
	}

}
