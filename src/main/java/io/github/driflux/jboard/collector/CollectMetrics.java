package io.github.driflux.jboard.collector;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
class CollectMetrics {

	enum Outcome {

		FETCHED, NOT_MODIFIED, FAILED

	}

	private final Map<Outcome, Timer> durations = new EnumMap<>(Outcome.class);

	private final Counter newItems;

	CollectMetrics(MeterRegistry registry) {
		for (Outcome outcome : Outcome.values()) {
			durations.put(outcome, Timer.builder("jboard.collect")
				.description("피드 한 번 수집에 걸린 시간과 결과")
				.tag("outcome", outcome.name().toLowerCase(Locale.ROOT))
				.publishPercentileHistogram()
				.register(registry));
		}
		this.newItems = Counter.builder("jboard.items.new").description("수집해서 새로 저장한 글 수").register(registry);
	}

	void record(Outcome outcome, long startedNanos) {
		durations.get(outcome).record(System.nanoTime() - startedNanos, TimeUnit.NANOSECONDS);
	}

	void addNewItems(int count) {
		newItems.increment(count);
	}

}
