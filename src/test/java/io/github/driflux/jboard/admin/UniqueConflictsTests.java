package io.github.driflux.jboard.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.driflux.jboard.TestcontainersConfiguration;
import io.github.driflux.jboard.collector.LoopbackAllowedConfiguration;
import io.github.driflux.jboard.source.Category;
import jakarta.persistence.EntityManager;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@Import({ TestcontainersConfiguration.class, LoopbackAllowedConfiguration.class })
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class UniqueConflictsTests {

	@Autowired
	EntityManager entityManager;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	JdbcClient jdbc;

	AtomicInteger attempts = new AtomicInteger();

	@BeforeEach
	void setUp() {
		jdbc.sql("DELETE FROM item_tag").update();
		jdbc.sql("DELETE FROM item").update();
		jdbc.sql("DELETE FROM source").update();
		jdbc.sql("DELETE FROM category").update();
		insertCategory("cloud");
	}

	@Test
	void retriesOnceWhenInsertHitsUniqueKey() {
		String result = UniqueConflicts.retryingOnce(() -> {
			if (attempts.incrementAndGet() == 1) {
				insertCategory("CLOUD");
			}
			return "second attempt";
		});

		assertThat(result).isEqualTo("second attempt");
		assertThat(attempts).hasValue(2);
	}

	@Test
	void secondUniqueConflictPropagates() {
		assertThatThrownBy(() -> UniqueConflicts.retryingOnce(() -> {
			attempts.incrementAndGet();
			insertCategory("Cloud");
			return null;
		})).isInstanceOf(RuntimeException.class);

		assertThat(attempts).hasValue(2);
	}

	@Test
	void otherFailuresAreNotRetried() {
		assertThatThrownBy(() -> UniqueConflicts.retryingOnce(() -> {
			attempts.incrementAndGet();
			insertCategory("x".repeat(101));
			return null;
		})).isInstanceOf(RuntimeException.class);

		assertThat(attempts).hasValue(1);
	}

	void insertCategory(String name) {
		transactions.executeWithoutResult(status -> entityManager.persist(new Category(name)));
	}

}
