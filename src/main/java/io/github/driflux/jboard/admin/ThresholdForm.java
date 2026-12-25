package io.github.driflux.jboard.admin;

import io.github.driflux.jboard.source.HealthThresholds;
import io.github.driflux.jboard.source.HealthThresholds.Overrides;
import java.util.LinkedHashMap;
import java.util.Map;

public record ThresholdForm(String unstableFailures, String brokenFailures, String dormantDays) {

	static final int MAX_FAILURES = 100;

	static final int MAX_DORMANT_DAYS = 3650;

	public ThresholdForm {
		unstableFailures = strip(unstableFailures);
		brokenFailures = strip(brokenFailures);
		dormantDays = strip(dormantDays);
	}

	static ThresholdForm of(HealthThresholds thresholds) {
		return new ThresholdForm(String.valueOf(thresholds.unstableFailures()), String.valueOf(thresholds.brokenFailures()),
				String.valueOf(thresholds.dormantDays()));
	}

	static ThresholdForm of(Overrides overrides) {
		return new ThresholdForm(text(overrides.unstableFailures()), text(overrides.brokenFailures()),
				text(overrides.dormantDays()));
	}

	Map<String, String> errors(boolean blankMeansDefault) {
		Map<String, String> errors = new LinkedHashMap<>();
		check(errors, "unstableFailures", unstableFailures, MAX_FAILURES, blankMeansDefault);
		check(errors, "brokenFailures", brokenFailures, MAX_FAILURES, blankMeansDefault);
		check(errors, "dormantDays", dormantDays, MAX_DORMANT_DAYS, blankMeansDefault);
		return errors;
	}

	HealthThresholds thresholds() {
		return new HealthThresholds(parse(unstableFailures), parse(brokenFailures), parse(dormantDays));
	}

	Overrides overrides() {
		return new Overrides(parse(unstableFailures), parse(brokenFailures), parse(dormantDays));
	}

	private static void check(Map<String, String> errors, String field, String value, int max, boolean blankMeansDefault) {
		if (value.isEmpty() && blankMeansDefault) {
			return;
		}
		Integer parsed = parse(value);
		if (parsed == null || parsed < 1 || parsed > max) {
			errors.put(field, "1~" + max + " 사이의 정수를 입력하세요.");
		}
	}

	private static Integer parse(String value) {
		return value.matches("[0-9]{1,9}") ? Integer.valueOf(value) : null;
	}

	private static String text(Integer value) {
		return value == null ? "" : value.toString();
	}

	private static String strip(String value) {
		return value == null ? "" : value.strip();
	}

}
