package io.github.driflux.jboard.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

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

	@Test
	void rejectsCostOutsideBcryptRange() {
		for (String cost : new String[] { "03", "32", "99" }) {
			assertThatIllegalArgumentException().isThrownBy(() -> new AdminProperties("admin", HASH.replace("$10$", "$" + cost + "$")));
		}
		assertThatCode(() -> new AdminProperties("admin", HASH.replace("$10$", "$04$"))).doesNotThrowAnyException();
		assertThatCode(() -> new AdminProperties("admin", HASH.replace("$10$", "$31$"))).doesNotThrowAnyException();
	}

	@Test
	void bindsFromEnvironmentVariablesKeepingDollarSigns() {
		StandardEnvironment environment = new StandardEnvironment();
		environment.getPropertySources()
			.replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
					new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
							Map.of("JBOARD_ADMIN_USERNAME", "operator", "JBOARD_ADMIN_PASSWORD_HASH", HASH)));

		AdminProperties properties = Binder.get(environment).bind("jboard.admin", AdminProperties.class).get();

		assertThat(properties.username()).isEqualTo("operator");
		assertThat(properties.passwordHash()).isEqualTo(HASH);
	}

}
