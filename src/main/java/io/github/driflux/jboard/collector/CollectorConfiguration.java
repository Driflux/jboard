package io.github.driflux.jboard.collector;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CollectorProperties.class)
class CollectorConfiguration {

	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

	@Bean
	AddressPolicy addressPolicy() {
		return AddressPolicy.publicOnly();
	}

	@Bean
	FeedFetcher feedFetcher(AddressPolicy addressPolicy, Clock clock) {
		return new FeedFetcher(addressPolicy, clock);
	}

	@Bean
	FeedParser feedParser() {
		return new FeedParser();
	}

}
