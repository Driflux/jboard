package io.github.driflux.jboard.collector;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class LoopbackAllowedConfiguration {

	@Bean
	@Primary
	AddressPolicy loopbackAllowedAddressPolicy() {
		return address -> address.isLoopbackAddress() || AddressPolicy.publicOnly().allows(address);
	}

}
