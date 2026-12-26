package io.github.driflux.jboard.alert;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AlertProperties.class)
class AlertConfiguration {

	private static final Logger log = LoggerFactory.getLogger(AlertConfiguration.class);

	private static final Set<String> WEBHOOK_SCHEMES = Set.of("http", "https");

	@Bean
	Notifier notifier(AlertProperties properties) {
		String webhook = properties.discordWebhookUrl();
		if (webhook == null || webhook.isBlank()) {
			return message -> {
				log.warn("discord webhook is not configured, alert not sent: {}", message);
				return true;
			};
		}
		return new DiscordNotifier(webhookUri(webhook.strip()));
	}

	static URI webhookUri(String webhook) {
		return parse(webhook)
			.filter(uri -> uri.getScheme() != null && WEBHOOK_SCHEMES.contains(uri.getScheme()) && uri.getHost() != null)
			.filter(AlertConfiguration::hasValidPort)
			.orElseThrow(() -> new IllegalStateException("jboard.alert.discord-webhook-url is not a valid http(s) URL"));
	}

	private static boolean hasValidPort(URI uri) {
		int port = uri.getPort();
		return port == -1 || (port >= 1 && port <= 65535);
	}

	private static Optional<URI> parse(String webhook) {
		try {
			return Optional.of(new URI(webhook));
		}
		catch (URISyntaxException e) {
			return Optional.empty();
		}
	}

}
