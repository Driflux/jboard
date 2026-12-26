package io.github.driflux.jboard.alert;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DiscordNotifierTests {

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@Test
	void messageIsPostedOnceWithoutMentionsAndCutToDiscordsLimit() {
		server.stubFor(post("/webhook").willReturn(aResponse().withStatus(204)));

		boolean sent = new DiscordNotifier(URI.create(server.baseUrl() + "/webhook")).send("@everyone " + "가".repeat(2500));

		JsonMapper json = JsonMapper.builder().build();
		List<JsonNode> bodies = server.findAll(postRequestedFor(urlEqualTo("/webhook")))
			.stream()
			.map(request -> json.readTree(request.getBodyAsString()))
			.toList();
		assertThat(sent).isTrue();
		assertThat(bodies).singleElement().satisfies(body -> {
			assertThat(body.get("content").asString()).hasSize(2000).startsWith("@everyone 가");
			assertThat(body.get("allowed_mentions").get("parse")).isEmpty();
		});
	}

	@Test
	void errorResponseOrUnreachableWebhookReportsFailure() {
		server.stubFor(post("/webhook").willReturn(aResponse().withStatus(429)));

		assertThat(new DiscordNotifier(URI.create(server.baseUrl() + "/webhook")).send("알림")).isFalse();
		assertThat(new DiscordNotifier(URI.create("http://127.0.0.1:9/webhook")).send("알림")).isFalse();
	}

	@Test
	void slowWebhookBodyDoesNotBlockCollection() {
		server.stubFor(post("/webhook")
			.willReturn(aResponse().withStatus(200).withBody("x".repeat(1024)).withChunkedDribbleDelay(30, 30_000)));

		boolean sent = assertTimeoutPreemptively(Duration.ofSeconds(15),
				() -> new DiscordNotifier(URI.create(server.baseUrl() + "/webhook")).send("알림"));

		assertThat(sent).isFalse();
	}

}
