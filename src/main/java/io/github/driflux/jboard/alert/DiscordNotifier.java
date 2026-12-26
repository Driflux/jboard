package io.github.driflux.jboard.alert;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

class DiscordNotifier implements Notifier {

	private static final Logger log = LoggerFactory.getLogger(DiscordNotifier.class);

	private static final Duration RESPONSE_DEADLINE = Duration.ofSeconds(10);

	private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	private final JsonMapper json = JsonMapper.builder().build();

	private final URI webhook;

	DiscordNotifier(URI webhook) {
		this.webhook = webhook;
	}

	@Override
	public boolean send(String message) {
		String content = AlertMessages.cut(message, AlertMessages.MAX_LENGTH);
		String body = json.writeValueAsString(Map.of("content", content, "allowed_mentions", Map.of("parse", List.of())));
		HttpRequest request = HttpRequest.newBuilder(webhook)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build();
		CompletableFuture<HttpResponse<Void>> response = client.sendAsync(request, HttpResponse.BodyHandlers.discarding());
		try {
			int status = response.get(RESPONSE_DEADLINE.toNanos(), TimeUnit.NANOSECONDS).statusCode();
			if (status / 100 != 2) {
				log.warn("discord webhook answered HTTP {}", status);
				return false;
			}
			return true;
		}
		catch (ExecutionException e) {
			log.warn("discord webhook request failed: {}", e.getCause().getClass().getSimpleName());
			return false;
		}
		catch (TimeoutException e) {
			response.cancel(true);
			log.warn("discord webhook did not answer within {}", RESPONSE_DEADLINE);
			return false;
		}
		catch (InterruptedException e) {
			response.cancel(true);
			Thread.currentThread().interrupt();
			return false;
		}
	}

}
