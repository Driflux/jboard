package io.github.driflux.jboard.admin;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.driflux.jboard.TestcontainersConfiguration;
import java.net.http.HttpResponse;
import java.util.Map;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class AdminLoginTests {

	@LocalServerPort
	int port;

	@Test
	void adminPagesRedirectAnonymousVisitorsToLogin() throws Exception {
		AdminSession anonymous = new AdminSession(port);

		for (String path : new String[] { "/admin", "/admin/anything" }) {
			HttpResponse<String> response = anonymous.get(path);
			assertThat(response.statusCode()).isEqualTo(302);
			assertThat(response.headers().firstValue("Location")).hasValueSatisfying(l -> assertThat(l).endsWith("/admin/login"));
		}
	}

	@Test
	void publicPagesAndHealthNeedNoLogin() throws Exception {
		AdminSession anonymous = new AdminSession(port);

		assertThat(anonymous.get("/").statusCode()).isEqualTo(200);
		assertThat(anonymous.get("/actuator/health").statusCode()).isEqualTo(200);
		assertThat(anonymous.get("/css/site.css").statusCode()).isEqualTo(200);
	}

	@Test
	void loginFormIsLabelledAndCarriesCsrfToken() throws Exception {
		Document login = new AdminSession(port).page("/admin/login");

		assertThat(login.select("label[for=username]")).hasSize(1);
		assertThat(login.select("input#username[autocomplete=username]")).hasSize(1);
		assertThat(login.select("input#password[type=password][autocomplete=current-password]")).hasSize(1);
		assertThat(login.select("form.stacked input[type=hidden][name=_csrf]").val()).isNotBlank();
	}

	@Test
	void correctPasswordOpensAdminAndLogoutClosesIt() throws Exception {
		AdminSession admin = new AdminSession(port).loggedIn();

		assertThat(admin.page("/admin").select("h1").text()).isEqualTo("관리");

		HttpResponse<String> logout = admin.submit("/admin", "form.logout", Map.of());
		assertThat(logout.statusCode()).isEqualTo(302);
		assertThat(admin.get("/admin").statusCode()).isEqualTo(302);
	}

	@Test
	void loggedInAdminSeesNoLogoutNoticeOnLoginPage() throws Exception {
		AdminSession admin = new AdminSession(port).loggedIn();

		Document login = admin.page("/admin/login?logout");

		assertThat(login.select("[role=status]")).isEmpty();
	}

	@Test
	void loginIssuesNewSessionId() throws Exception {
		AdminSession admin = new AdminSession(port);
		admin.page("/admin/login");
		String before = admin.sessionId();

		admin.loggedIn();

		assertThat(before).isNotNull();
		assertThat(admin.sessionId()).isNotNull().isNotEqualTo(before);
	}

	@Test
	void wrongPasswordShowsErrorAndGrantsNothing() throws Exception {
		AdminSession visitor = new AdminSession(port);

		HttpResponse<String> response = visitor.login(AdminSession.USERNAME, "wrong-password");

		assertThat(response.headers().firstValue("Location")).hasValueSatisfying(l -> assertThat(l).endsWith("/admin/login?error"));
		assertThat(visitor.page("/admin/login?error").select("[role=alert]").text()).contains("맞지 않습니다");
		assertThat(visitor.get("/admin").statusCode()).isEqualTo(302);
	}

	@Test
	void loginWithoutCsrfTokenIsRejected() throws Exception {
		HttpResponse<String> response = new AdminSession(port).post("/admin/login",
				Map.of("username", AdminSession.USERNAME, "password", AdminSession.PASSWORD));

		assertThat(response.statusCode()).isEqualTo(403);
	}

	@Test
	void publicSearchFormCarriesNoCsrfToken() throws Exception {
		Document home = new AdminSession(port).page("/");

		assertThat(home.select("form[role=search] input[name=_csrf]")).isEmpty();
	}

}
