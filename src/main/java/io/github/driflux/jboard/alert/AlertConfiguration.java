package io.github.driflux.jboard.alert;

import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AlertProperties.class)
class AlertConfiguration {

	private static final Logger log = LoggerFactory.getLogger(AlertConfiguration.class);

	@Bean
	Notifier notifier(AlertProperties properties) {
		String webhook = properties.discordWebhookUrl();
		if (webhook == null || webhook.isBlank()) {
			return message -> {
				log.warn("discord webhook is not configured, alert not sent: {}", message);
				return true;
			};
		}
		return new DiscordNotifier(URI.create(webhook));
	}

}
