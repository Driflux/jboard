package io.github.driflux.jboard.collector;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

@FunctionalInterface
public interface AddressPolicy {

	boolean allows(InetAddress address);

	static AddressPolicy publicOnly() {
		return address -> !(address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
				|| address.isSiteLocalAddress() || address.isMulticastAddress() || isUniqueLocal(address)
				|| isSharedAddressSpace(address));
	}

	private static boolean isUniqueLocal(InetAddress address) {
		return address instanceof Inet6Address && (address.getAddress()[0] & 0xfe) == 0xfc;
	}

	private static boolean isSharedAddressSpace(InetAddress address) {
		byte[] octets = address.getAddress();
		return address instanceof Inet4Address && (octets[0] & 0xff) == 100 && (octets[1] & 0xc0) == 64;
	}

}
