package io.github.driflux.jboard.alert;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

class DiscordNotifier implements Notifier {

	static final int MAX_CONTENT_LENGTH = 2000;

	private static final Logger log = LoggerFactory.getLogger(DiscordNotifier.class);

	private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	private final JsonMapper json = JsonMapper.builder().build();

	private final URI webhook;

	DiscordNotifier(URI webhook) {
		this.webhook = webhook;
	}

	@Override
	public boolean send(String message) {
		for (String content : contents(message)) {
			if (!post(content)) {
				return false;
			}
		}
		return true;
	}

	private boolean post(String content) {
		String body = json.writeValueAsString(Map.of("content", content, "allowed_mentions", Map.of("parse", List.of())));
		HttpRequest request = HttpRequest.newBuilder(webhook)
			.timeout(Duration.ofSeconds(10))
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build();
		try {
			int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
			if (status / 100 != 2) {
				log.warn("discord webhook answered HTTP {}", status);
				return false;
			}
			return true;
		}
		catch (IOException e) {
			log.warn("discord webhook request failed: {}", e.getClass().getSimpleName());
			return false;
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	static List<String> contents(String message) {
		List<String> contents = new ArrayList<>();
		StringBuilder current = new StringBuilder();
		for (String line : message.split("\n")) {
			for (int start = 0; start < Math.max(line.length(), 1); start += MAX_CONTENT_LENGTH) {
				String piece = line.substring(start, Math.min(line.length(), start + MAX_CONTENT_LENGTH));
				if (!current.isEmpty() && current.length() + 1 + piece.length() > MAX_CONTENT_LENGTH) {
					contents.add(current.toString());
					current.setLength(0);
				}
				if (!current.isEmpty()) {
					current.append('\n');
				}
				current.append(piece);
			}
		}
		if (!current.isEmpty()) {
			contents.add(current.toString());
		}
		return contents;
	}

}
