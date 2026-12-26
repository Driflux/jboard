package io.github.driflux.jboard.admin;

import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("jboard.admin")
public record AdminProperties(String username, String passwordHash) {

	private static final Pattern BCRYPT_HASH = Pattern.compile("\\$2[aby]\\$(0[4-9]|[12][0-9]|3[01])\\$[./A-Za-z0-9]{53}");

	public AdminProperties {
		if (username == null || username.isBlank()) {
			throw new IllegalArgumentException("jboard.admin.username (JBOARD_ADMIN_USERNAME) is required");
		}
		if (passwordHash == null || !BCRYPT_HASH.matcher(passwordHash).matches()) {
			throw new IllegalArgumentException("jboard.admin.password-hash (JBOARD_ADMIN_PASSWORD_HASH) must be a BCrypt hash");
		}
	}

}
