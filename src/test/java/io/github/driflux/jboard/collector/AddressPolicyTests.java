package io.github.driflux.jboard.collector;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AddressPolicyTests {

	@ParameterizedTest
	@ValueSource(strings = { "127.0.0.1", "::1", "0.0.0.0", "10.1.2.3", "172.16.0.1", "192.168.0.10", "169.254.169.254",
			"fe80::1", "fc00::1", "fd12:3456::1", "224.0.0.1", "ff02::1", "100.64.0.1", "100.127.255.254",
			"::ffff:127.0.0.1", "::ffff:10.0.0.1" })
	void publicOnlyBlocksNonPublicAddresses(String address) throws Exception {
		assertThat(AddressPolicy.publicOnly().allows(InetAddress.getByName(address))).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "93.184.216.34", "1.1.1.1", "100.63.255.255", "100.128.0.1", "172.32.0.1",
			"2606:4700:4700::1111" })
	void publicOnlyAllowsPublicAddresses(String address) throws Exception {
		assertThat(AddressPolicy.publicOnly().allows(InetAddress.getByName(address))).isTrue();
	}

}
