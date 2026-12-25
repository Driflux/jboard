package io.github.driflux.jboard.alert;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.databind.json.JsonMapper;

class DiscordNotifierTests {

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@Test
	void longMessageIsSentInPiecesThatFitDiscordsLimitAndKeepEveryLine() {
		server.stubFor(post("/webhook").willReturn(aResponse().withStatus(204)));
		String line = "- " + "가".repeat(98);
		String message = String.join("\n", Collections.nCopies(50, line));

		boolean sent = new DiscordNotifier(URI.create(server.baseUrl() + "/webhook")).send(message);

		JsonMapper json = JsonMapper.builder().build();
		List<String> contents = server.findAll(postRequestedFor(urlEqualTo("/webhook")))
			.stream()
			.map(request -> json.readTree(request.getBodyAsString()).get("content").asString())
			.toList();
		assertThat(sent).isTrue();
		assertThat(contents).hasSizeGreaterThan(1).allSatisfy(content -> assertThat(content.length()).isLessThanOrEqualTo(2000));
		assertThat(String.join("\n", contents)).isEqualTo(message);
	}

	@Test
	void lineLongerThanTheLimitIsCut() {
		List<String> contents = DiscordNotifier.contents("x".repeat(4500));

		assertThat(contents).extracting(String::length).containsExactly(2000, 2000, 500);
	}

	@Test
	void errorResponseOrUnreachableWebhookReportsFailure() {
		server.stubFor(post("/webhook").willReturn(aResponse().withStatus(429)));

		assertThat(new DiscordNotifier(URI.create(server.baseUrl() + "/webhook")).send("알림")).isFalse();
		assertThat(new DiscordNotifier(URI.create("http://127.0.0.1:9/webhook")).send("알림")).isFalse();
	}

}
