package io.github.driflux.jboard.collector;

import java.net.URI;

final class RelativeUri {

	private RelativeUri() {
	}

	static URI resolve(URI base, URI reference) {
		boolean queryOnly = reference.getScheme() == null && reference.getRawAuthority() == null
				&& reference.getRawPath().isEmpty() && reference.getRawQuery() != null;
		if (queryOnly) {
			String fragment = reference.getRawFragment() == null ? "" : "#" + reference.getRawFragment();
			return URI.create(base.getScheme() + "://" + base.getRawAuthority() + base.getRawPath() + "?" + reference.getRawQuery()
					+ fragment);
		}
		return base.resolve(reference);
	}

}
