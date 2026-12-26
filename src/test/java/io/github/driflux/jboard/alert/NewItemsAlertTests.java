package io.github.driflux.jboard.alert;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NewItemsAlertTests {

	@ParameterizedTest
	@CsvSource({ "PT1H, 1시간", "PT2H, 2시간", "PT30M, 30분", "PT90M, 90분", "PT30S, 30초", "PT90S, 90초", "PT1H0M30S, 3630초" })
	void quietWindowIsDescribedInTheLargestUnitThatDividesItExactly(Duration window, String description) {
		assertThat(NewItemsAlert.describe(window)).isEqualTo(description);
	}

}
