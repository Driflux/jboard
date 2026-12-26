package io.github.driflux.jboard.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

public class AdminSession {

	public static final String USERNAME = "admin";

	public static final String PASSWORD = "jboard-test-password";

	private final String base;

	private final CookieManager cookies = new CookieManager();

	private final HttpClient client = HttpClient.newBuilder()
		.cookieHandler(cookies)
		.followRedirects(HttpClient.Redirect.NEVER)
		.build();

	public AdminSession(int port) {
		this.base = "http://localhost:" + port;
	}

	public String sessionId() {
		return cookies.getCookieStore()
			.getCookies()
			.stream()
			.filter(cookie -> cookie.getName().equals("JSESSIONID"))
			.map(HttpCookie::getValue)
			.findFirst()
			.orElse(null);
	}

	public HttpResponse<String> get(String path) throws IOException, InterruptedException {
		return client.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString());
	}

	public Document page(String path) throws IOException, InterruptedException {
		HttpResponse<String> response = get(path);
		assertThat(response.statusCode()).as("GET %s", path).isEqualTo(200);
		return Jsoup.parse(response.body());
	}

	public HttpResponse<String> post(String path, Map<String, String> form) throws IOException, InterruptedException {
		String body = form.entrySet()
			.stream()
			.map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
			.collect(Collectors.joining("&"));
		return client.send(HttpRequest.newBuilder(URI.create(base + path))
			.header("Content-Type", "application/x-www-form-urlencoded")
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build(), HttpResponse.BodyHandlers.ofString());
	}

	public HttpResponse<String> submit(String pagePath, String formSelector, Map<String, String> fields)
			throws IOException, InterruptedException {
		Document page = page(pagePath);
		var form = page.selectFirst(formSelector);
		assertThat(form).as("form %s on %s", formSelector, pagePath).isNotNull();
		assertThat(form.attr("method")).as("method of form %s on %s", formSelector, pagePath).isEqualToIgnoringCase("post");
		Map<String, String> values = new LinkedHashMap<>();
		form.select("input[type=hidden]").forEach(input -> values.put(input.attr("name"), input.val()));
		values.putAll(fields);
		return post(form.attr("action"), values);
	}

	public HttpResponse<String> login(String username, String password) throws IOException, InterruptedException {
		return submit("/admin/login", "form.stacked", Map.of("username", username, "password", password));
	}

	public AdminSession loggedIn() throws IOException, InterruptedException {
		HttpResponse<String> response = login(USERNAME, PASSWORD);
		assertThat(response.headers().firstValue("Location")).hasValueSatisfying(location -> assertThat(location).endsWith("/admin"));
		return this;
	}

}
