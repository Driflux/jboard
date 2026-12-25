package io.github.driflux.jboard.collector;

import io.github.driflux.jboard.collector.FetchResult.Failed;
import io.github.driflux.jboard.collector.FetchResult.Fetched;
import io.github.driflux.jboard.collector.FetchResult.NotModified;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class FeedFetcher {

	static final String USER_AGENT = "jboard-feed-fetcher/0.1";

	private static final Set<String> ALLOWED_SCHEMES = Set.of("http", "https");

	private static final Set<Integer> REDIRECT_STATUSES = Set.of(301, 302, 303, 307, 308);

	private static final Set<Integer> PERMANENT_REDIRECT_STATUSES = Set.of(301, 308);

	private final AddressPolicy addressPolicy;

	private final Clock clock;

	private final FetchLimits limits;

	private final HostResolver resolver;

	private final HttpClient client;

	public FeedFetcher(AddressPolicy addressPolicy, Clock clock) {
		this(addressPolicy, clock, FetchLimits.DEFAULT, HostResolver.SYSTEM);
	}

	FeedFetcher(AddressPolicy addressPolicy, Clock clock, FetchLimits limits, HostResolver resolver) {
		this.addressPolicy = addressPolicy;
		this.clock = clock;
		this.limits = limits;
		this.resolver = resolver;
		this.client = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NEVER)
			.proxy(HttpClient.Builder.NO_PROXY)
			.connectTimeout(limits.connectTimeout())
			.build();
	}

	public FetchResult fetch(URI feedUrl, ConditionalHeaders validators) {
		return fetch(feedUrl, validators, RequestBudget.of(limits.maxRedirects() + 1));
	}

	FetchResult fetch(URI feedUrl, ConditionalHeaders validators, RequestBudget budget) {
		long deadline = System.nanoTime() + limits.totalTimeout().toNanos();
		URI target = feedUrl;
		boolean permanent = true;
		for (int redirects = 0;; redirects++) {
			HttpResponse<byte[]> response;
			try {
				Optional<String> rejection = rejection(target, deadline);
				if (rejection.isPresent()) {
					return Failed.of(rejection.get());
				}
				if (!budget.take()) {
					return Failed.of("request budget exhausted: " + target.getHost());
				}
				response = send(request(target, validators), deadline);
			}
			catch (TimeoutException e) {
				return Failed.of("timeout after " + limits.totalTimeout() + ": " + target.getHost());
			}
			catch (IOException e) {
				return Failed.of("request failed: " + target.getHost() + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
			}
			if (!REDIRECT_STATUSES.contains(response.statusCode())) {
				return outcome(response, redirects > 0 && permanent ? Optional.of(target) : Optional.empty());
			}
			if (redirects == limits.maxRedirects()) {
				return Failed.of("too many redirects: " + feedUrl.getHost());
			}
			Optional<URI> next = redirectTarget(target, response);
			if (next.isEmpty()) {
				return Failed.of("invalid redirect from " + target.getHost());
			}
			permanent &= PERMANENT_REDIRECT_STATUSES.contains(response.statusCode());
			target = next.get();
		}
	}

	private Optional<String> rejection(URI uri, long deadline) throws TimeoutException, IOException {
		String scheme = uri.getScheme();
		if (scheme == null || !ALLOWED_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT))) {
			return Optional.of("unsupported scheme: " + scheme);
		}
		if (uri.getRawUserInfo() != null) {
			return Optional.of("user info not allowed: " + uri.getHost());
		}
		String host = uri.getHost();
		if (host == null) {
			return Optional.of("missing host");
		}
		InetAddress[] addresses;
		try {
			addresses = resolve(host, deadline);
		}
		catch (UnknownHostException e) {
			return Optional.of("unknown host: " + host);
		}
		for (InetAddress address : addresses) {
			if (!addressPolicy.allows(address)) {
				return Optional.of("blocked address: " + host + " -> " + address.getHostAddress());
			}
		}
		return Optional.empty();
	}

	private InetAddress[] resolve(String host, long deadline) throws UnknownHostException, TimeoutException, IOException {
		FutureTask<InetAddress[]> lookup = new FutureTask<>(() -> resolver.resolve(host));
		Thread.startVirtualThread(lookup);
		return await(lookup, deadline);
	}

	private HttpRequest request(URI uri, ConditionalHeaders validators) {
		HttpRequest.Builder builder = HttpRequest.newBuilder(uri).GET().header("User-Agent", USER_AGENT);
		if (validators.etag() != null) {
			builder.header("If-None-Match", validators.etag());
		}
		if (validators.lastModified() != null) {
			builder.header("If-Modified-Since", validators.lastModified());
		}
		return builder.build();
	}

	private HttpResponse<byte[]> send(HttpRequest request, long deadline) throws IOException, TimeoutException {
		if (deadline - System.nanoTime() <= 0) {
			throw new TimeoutException();
		}
		return await(client.sendAsync(request, BodyHandlers.limiting(BodyHandlers.ofByteArray(), limits.maxBodyBytes())),
				deadline);
	}

	private static <T> T await(Future<T> future, long deadline) throws IOException, TimeoutException {
		try {
			return future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException e) {
			future.cancel(true);
			throw e;
		}
		catch (InterruptedException e) {
			future.cancel(true);
			Thread.currentThread().interrupt();
			throw new IOException("interrupted", e);
		}
		catch (ExecutionException e) {
			throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
		}
	}

	private Optional<URI> redirectTarget(URI current, HttpResponse<byte[]> response) {
		try {
			return response.headers().firstValue("Location").map(location -> RelativeUri.resolve(current, URI.create(location.strip())));
		}
		catch (IllegalArgumentException e) {
			return Optional.empty();
		}
	}

	private FetchResult outcome(HttpResponse<byte[]> response, Optional<URI> movedPermanentlyTo) {
		int status = response.statusCode();
		return switch (status) {
			case 200 -> new Fetched(response.body(), validators(response), response.uri(), movedPermanentlyTo);
			case 304 -> new NotModified(validators(response), movedPermanentlyTo);
			case 429, 503 -> new Failed("HTTP " + status, response.headers().firstValue("Retry-After").flatMap(this::retryAfter));
			default -> Failed.of("HTTP " + status);
		};
	}

	private static ConditionalHeaders validators(HttpResponse<byte[]> response) {
		return new ConditionalHeaders(response.headers().firstValue("ETag").orElse(null),
				response.headers().firstValue("Last-Modified").orElse(null));
	}

	private Optional<Duration> retryAfter(String value) {
		String trimmed = value.trim();
		if (!trimmed.isEmpty() && trimmed.chars().allMatch(c -> c >= '0' && c <= '9')) {
			try {
				return Optional.of(Duration.ofSeconds(Long.parseLong(trimmed)));
			}
			catch (NumberFormatException e) {
				return Optional.empty();
			}
		}
		try {
			ZonedDateTime retryAt = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME);
			Duration wait = Duration.between(clock.instant(), retryAt.toInstant());
			return Optional.of(wait.isNegative() ? Duration.ZERO : wait);
		}
		catch (DateTimeParseException e) {
			return Optional.empty();
		}
	}

}
