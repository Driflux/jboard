package io.github.driflux.jboard.collector;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("jboard.collector")
public record CollectorProperties(Duration interval, Duration maxBackoff) {
}
