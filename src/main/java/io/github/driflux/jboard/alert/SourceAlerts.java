package io.github.driflux.jboard.alert;

import io.github.driflux.jboard.alert.AlertMessages.Batch;
import io.github.driflux.jboard.alert.AlertStates.AlertState;
import io.github.driflux.jboard.source.SourceHealth;
import io.github.driflux.jboard.source.SourceRow;
import io.github.driflux.jboard.source.SourceRows;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class SourceAlerts {

	private static final Set<SourceHealth> DIGESTED = Set.of(SourceHealth.UNSTABLE, SourceHealth.DORMANT);

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.of("Asia/Seoul"));

	private final SourceRows rows;

	private final AlertStates states;

	private final Notifier notifier;

	SourceAlerts(SourceRows rows, AlertStates states, Notifier notifier) {
		this.rows = rows;
		this.states = states;
		this.notifier = notifier;
	}

	@Scheduled(fixedDelayString = "${jboard.alert.check-interval}", initialDelayString = "${jboard.alert.check-interval}")
	public void check() {
		Map<String, AlertState> known = states.all();
		List<SourceRow> broken = new ArrayList<>();
		for (SourceRow row : rows.all()) {
			AlertState before = known.get(subject(row));
			if (row.health() == SourceHealth.ARCHIVED || (before != null && before.state().equals(row.health().name()))) {
				continue;
			}
			if (row.health() == SourceHealth.BROKEN) {
				broken.add(row);
			}
			else {
				states.save(subject(row), row.health().name(), DIGESTED.contains(row.health()));
			}
		}
		for (Batch<SourceRow> batch : AlertMessages.batches("[jboard] 출처 끊김", broken, SourceAlerts::brokenLine)) {
			if (!notifier.send(batch.text())) {
				return;
			}
			batch.items().forEach(row -> states.save(subject(row), SourceHealth.BROKEN.name(), false));
		}
	}

	@Scheduled(cron = "${jboard.alert.digest-cron}", zone = "Asia/Seoul")
	public void digest() {
		check();
		Map<String, AlertState> known = states.all();
		List<SourceRow> pending = rows.all()
			.stream()
			.filter(row -> DIGESTED.contains(row.health()))
			.filter(row -> known.containsKey(subject(row)) && known.get(subject(row)).digestPending()
					&& known.get(subject(row)).state().equals(row.health().name()))
			.sorted(Comparator.comparing(SourceRow::health))
			.toList();
		for (Batch<SourceRow> batch : AlertMessages.batches(digestHeader(pending), pending, SourceAlerts::digestLine)) {
			if (!notifier.send(batch.text())) {
				return;
			}
			states.clearDigest(batch.items().stream().map(SourceAlerts::subject).toList());
		}
	}

	private static String brokenLine(SourceRow row) {
		return "- " + row.name() + ": " + failures(row);
	}

	private static String digestHeader(List<SourceRow> pending) {
		Map<SourceHealth, Long> counts = pending.stream()
			.collect(Collectors.groupingBy(SourceRow::health, () -> new EnumMap<>(SourceHealth.class), Collectors.counting()));
		return counts.entrySet()
			.stream()
			.map(count -> count.getKey().label() + " " + count.getValue() + "곳")
			.collect(Collectors.joining(", ", "[jboard] 출처 상태 하루 요약: ", ""));
	}

	private static String digestLine(SourceRow row) {
		return "- [" + row.health().label() + "] " + row.name() + ": " + (row.health() == SourceHealth.UNSTABLE ? failures(row)
				: row.lastNewItemAt() == null ? "수집한 글 없음" : "마지막 새 글 " + DATE.format(row.lastNewItemAt()));
	}

	private static String failures(SourceRow row) {
		return "연속 실패 " + row.consecutiveFailures() + "회, 최근 오류 " + Objects.requireNonNullElse(row.lastError(), "없음");
	}

	private static String subject(SourceRow row) {
		return "source:" + row.id();
	}

}
