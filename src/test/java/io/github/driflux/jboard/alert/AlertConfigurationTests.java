package io.github.driflux.jboard.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class AlertConfigurationTests {

	@Test
	void invalidWebhookIsRejectedWithoutRevealingItsToken() {
		AlertProperties properties = new AlertProperties("https://discord.com/api/webhooks/1/secret-token with space",
				Duration.ofHours(1));

		assertThatThrownBy(() -> new AlertConfiguration().notifier(properties)).isInstanceOf(IllegalStateException.class)
			.hasNoCause()
			.satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret-token"));
	}

	@Test
	void webhookMustBeAnHttpUrlWithAHost() {
		assertThatThrownBy(() -> AlertConfiguration.webhookUri("file:///etc/secret-token")).isInstanceOf(IllegalStateException.class)
			.hasNoCause();
		assertThatThrownBy(() -> AlertConfiguration.webhookUri("discord.com/api/webhooks/1/secret-token"))
			.isInstanceOf(IllegalStateException.class)
			.hasNoCause()
			.satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret-token"));
		assertThat(AlertConfiguration.webhookUri("https://discord.com/api/webhooks/1/token")).hasHost("discord.com");
	}

	@Test
	void invalidWebhookPortPreventsStartup() {
		AlertProperties properties = new AlertProperties("https://example.org:65536/webhook", Duration.ofHours(1));

		assertThatThrownBy(() -> new AlertConfiguration().notifier(properties)).isInstanceOf(IllegalStateException.class)
			.hasNoCause()
			.satisfies(e -> assertThat(e.getMessage()).doesNotContain("example.org"));
		assertThatThrownBy(() -> AlertConfiguration.webhookUri("https://example.org:0/webhook"))
			.isInstanceOf(IllegalStateException.class);
		assertThat(AlertConfiguration.webhookUri("https://example.org:65535/webhook")).hasPort(65535);
	}

}
