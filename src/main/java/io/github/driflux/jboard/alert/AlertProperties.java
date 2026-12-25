package io.github.driflux.jboard.alert;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("jboard.alert")
public record AlertProperties(String discordWebhookUrl, Duration quietWindow) {
}
