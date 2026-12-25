package io.github.driflux.jboard.admin;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class AdminPropertiesTests {

	static final String HASH = "$2y$10$wi9.mVNM55blu.pnLeBs1usqZaw/e4ZqYoisgAYE4/BdI00qqFez.";

	@Test
	void acceptsUsernameWithBcryptHash() {
		assertThatCode(() -> new AdminProperties("admin", HASH)).doesNotThrowAnyException();
	}

	@Test
	void rejectsMissingUsername() {
		assertThatIllegalArgumentException().isThrownBy(() -> new AdminProperties(null, HASH));
		assertThatIllegalArgumentException().isThrownBy(() -> new AdminProperties(" ", HASH));
	}

	@Test
	void rejectsPlainPasswordOrMissingHash() {
		assertThatIllegalArgumentException().isThrownBy(() -> new AdminProperties("admin", null));
		assertThatIllegalArgumentException().isThrownBy(() -> new AdminProperties("admin", "jboard-test-password"));
		assertThatIllegalArgumentException().isThrownBy(() -> new AdminProperties("admin", "{bcrypt}" + HASH));
	}

}
