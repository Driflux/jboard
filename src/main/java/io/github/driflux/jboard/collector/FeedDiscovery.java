package io.github.driflux.jboard.collector;

import io.github.driflux.jboard.collector.FetchResult.Failed;
import io.github.driflux.jboard.collector.FetchResult.Fetched;
import io.github.driflux.jboard.collector.FetchResult.NotModified;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class FeedDiscovery {

	static final int MAX_CANDIDATES = 3;

	static final int MAX_REQUESTS = 5;

	private final FeedFetcher fetcher;

	private final FeedParser parser;

	FeedDiscovery(FeedFetcher fetcher, FeedParser parser) {
		this.fetcher = fetcher;
		this.parser = parser;
	}

	public sealed interface Result {

		record Found(List<String> feedUrls) implements Result {

			public Found {
				feedUrls = List.copyOf(feedUrls);
			}

		}

		record NotFound(String reason) implements Result {
		}

	}

	public Result discover(String address) {
		URI page;
		try {
			page = URI.create(address.strip());
		}
		catch (IllegalArgumentException e) {
			return new Result.NotFound("주소 형식이 올바르지 않습니다.");
		}
		RequestBudget budget = RequestBudget.of(MAX_REQUESTS);
		return switch (fetcher.fetch(page, ConditionalHeaders.NONE, budget)) {
			case Failed failed -> new Result.NotFound("페이지를 가져오지 못했습니다: " + failed.reason());
			case NotModified notModified -> new Result.NotFound("페이지를 가져오지 못했습니다: 304");
			case Fetched fetched -> fromPage(page, fetched, budget);
		};
	}

	private Result fromPage(URI page, Fetched fetched, RequestBudget budget) {
		if (isFeed(fetched.body(), fetched.uri())) {
			return new Result.Found(List.of(page.toString()));
		}
		List<URI> links = FeedLinks.in(new String(fetched.body(), StandardCharsets.UTF_8), fetched.uri(), MAX_CANDIDATES);
		if (links.isEmpty()) {
			return new Result.NotFound("페이지에서 RSS·Atom 피드 링크를 찾지 못했습니다. 피드 주소를 직접 입력하세요.");
		}
		List<String> feeds = new ArrayList<>();
		List<String> rejections = new ArrayList<>();
		for (URI candidate : links) {
			rejection(candidate, budget).ifPresentOrElse(reason -> rejections.add(candidate + " (" + reason + ")"),
					() -> feeds.add(candidate.toString()));
		}
		return feeds.isEmpty()
				? new Result.NotFound("피드 링크를 찾았지만 피드로 확인하지 못했습니다: " + String.join(", ", rejections) + ". 피드 주소를 직접 입력하세요.")
				: new Result.Found(feeds);
	}

	private Optional<String> rejection(URI candidate, RequestBudget budget) {
		if (budget.remaining() == 0) {
			return Optional.of("요청 한도를 다 써서 확인하지 않음");
		}
		return switch (fetcher.fetch(candidate, ConditionalHeaders.NONE, budget)) {
			case Failed failed -> Optional.of(failed.reason());
			case NotModified notModified -> Optional.of("304");
			case Fetched fetched -> isFeed(fetched.body(), candidate) ? Optional.empty() : Optional.of("RSS·Atom으로 읽을 수 없음");
		};
	}

	private boolean isFeed(byte[] body, URI uri) {
		try {
			parser.parse(body, uri);
			return true;
		}
		catch (FeedParseException e) {
			return false;
		}
	}

}
