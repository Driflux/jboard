package io.github.driflux.jboard.alert;

import io.github.driflux.jboard.alert.AlertStates.AlertState;
import io.github.driflux.jboard.source.SourceHealth;
import io.github.driflux.jboard.source.SourceRow;
import io.github.driflux.jboard.source.SourceRows;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
		if (!broken.isEmpty() && notifier.send(brokenMessage(broken))) {
			broken.forEach(row -> states.save(subject(row), SourceHealth.BROKEN.name(), false));
		}
	}

	@Scheduled(cron = "${jboard.alert.digest-cron}", zone = "Asia/Seoul")
	public void digest() {
		Map<String, AlertState> known = states.all();
		List<SourceRow> pending = rows.all()
			.stream()
			.filter(row -> DIGESTED.contains(row.health()))
			.filter(row -> known.containsKey(subject(row)) && known.get(subject(row)).digestPending())
			.toList();
		if (!pending.isEmpty() && notifier.send(digestMessage(pending))) {
			states.clearDigest(pending.stream().map(SourceAlerts::subject).toList());
		}
	}

	private static String brokenMessage(List<SourceRow> broken) {
		StringBuilder message = new StringBuilder("[jboard] 출처 끊김");
		broken.forEach(row -> message.append("\n- ").append(row.name()).append(": 연속 실패 ")
			.append(row.consecutiveFailures()).append("회, 최근 오류 ").append(row.lastError()));
		return message.toString();
	}

	private static String digestMessage(List<SourceRow> pending) {
		StringBuilder message = new StringBuilder("[jboard] 출처 상태 하루 요약");
		for (SourceHealth health : List.of(SourceHealth.UNSTABLE, SourceHealth.DORMANT)) {
			List<SourceRow> group = pending.stream().filter(row -> row.health() == health).toList();
			if (!group.isEmpty()) {
				message.append("\n").append(health.label()).append(' ').append(group.size()).append("곳");
				group.forEach(row -> message.append("\n- ").append(row.name()).append(": ").append(detail(row)));
			}
		}
		return message.toString();
	}

	private static String detail(SourceRow row) {
		if (row.health() == SourceHealth.UNSTABLE) {
			return "연속 실패 " + row.consecutiveFailures() + "회, 최근 오류 " + row.lastError();
		}
		return row.lastNewItemAt() == null ? "수집한 글 없음" : "마지막 새 글 " + DATE.format(row.lastNewItemAt());
	}

	private static String subject(SourceRow row) {
		return "source:" + row.id();
	}

}
