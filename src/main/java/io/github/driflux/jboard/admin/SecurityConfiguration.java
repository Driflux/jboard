package io.github.driflux.jboard.admin;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdminProperties.class)
class SecurityConfiguration {

	static final String ADMIN_ROLE = "ADMIN";

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		http.authorizeHttpRequests(requests -> requests.requestMatchers("/admin/login")
			.permitAll()
			.requestMatchers("/admin", "/admin/**")
			.hasRole(ADMIN_ROLE)
			.anyRequest()
			.permitAll())
			.formLogin(login -> login.loginPage("/admin/login").defaultSuccessUrl("/admin", true))
			.logout(logout -> logout.logoutUrl("/admin/logout").logoutSuccessUrl("/"));
		return http.build();
	}

	@Bean
	UserDetailsService adminAccount(AdminProperties properties) {
		return new InMemoryUserDetailsManager(
				User.withUsername(properties.username()).password(properties.passwordHash()).roles(ADMIN_ROLE).build());
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

}
