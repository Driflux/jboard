package io.github.driflux.jboard.collector;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.driflux.jboard.collector.FetchResult.Failed;
import io.github.driflux.jboard.collector.FetchResult.Fetched;
import io.github.driflux.jboard.collector.FetchResult.NotModified;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class FeedFetcherTests {

	static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");

	static final AddressPolicy LOOPBACK_ALLOWED = address -> address.isLoopbackAddress()
			|| AddressPolicy.publicOnly().allows(address);

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	FeedFetcher fetcher = new FeedFetcher(LOOPBACK_ALLOWED, Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void returnsBodyAndReceivedValidators() {
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(200)
			.withHeader("ETag", "\"v1\"")
			.withHeader("Last-Modified", "Sun, 06 Dec 2026 10:00:00 GMT")
			.withBody("<rss/>")));

		FetchResult result = fetcher.fetch(url("/feed.xml"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Fetched.class, fetched -> {
			assertThat(fetched.body()).asString().isEqualTo("<rss/>");
			assertThat(fetched.validators())
				.isEqualTo(new ConditionalHeaders("\"v1\"", "Sun, 06 Dec 2026 10:00:00 GMT"));
		});
		server.verify(getRequestedFor(urlEqualTo("/feed.xml")).withHeader("User-Agent", equalTo("jboard-feed-fetcher/0.1"))
			.withHeader("If-None-Match", absent())
			.withHeader("If-Modified-Since", absent()));
	}

	@Test
	void keepsMissingValidatorAbsent() {
		server.stubFor(get("/releases.atom").willReturn(aResponse().withStatus(200).withHeader("ETag", "W/\"abc\"").withBody("<feed/>")));

		FetchResult result = fetcher.fetch(url("/releases.atom"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Fetched.class,
				fetched -> assertThat(fetched.validators()).isEqualTo(new ConditionalHeaders("W/\"abc\"", null)));
	}

	@Test
	void sendsOnlyReceivedValidatorsAndReportsNotModified() {
		server.stubFor(get("/releases.atom").withHeader("If-None-Match", equalTo("W/\"abc\""))
			.willReturn(aResponse().withStatus(304)));

		FetchResult result = fetcher.fetch(url("/releases.atom"), new ConditionalHeaders("W/\"abc\"", null));

		assertThat(result).isEqualTo(new NotModified(ConditionalHeaders.NONE, Optional.empty()));
		server.verify(getRequestedFor(urlEqualTo("/releases.atom")).withHeader("If-Modified-Since", absent()));
	}

	@Test
	void reportsFinalAddressWhenEveryRedirectIsPermanent() {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/middle.rss")));
		server.stubFor(get("/middle.rss").willReturn(aResponse().withStatus(308).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(200).withBody("<rss/>")));

		FetchResult result = fetcher.fetch(url("/old.rss"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Fetched.class,
				fetched -> assertThat(fetched.movedPermanentlyTo()).contains(url("/new.rss")));
	}

	@Test
	void temporaryRedirectAnywhereInTheChainIsNotAMove() {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/middle.rss")));
		server.stubFor(get("/middle.rss").willReturn(aResponse().withStatus(302).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(200).withBody("<rss/>")));

		FetchResult result = fetcher.fetch(url("/old.rss"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Fetched.class,
				fetched -> assertThat(fetched.movedPermanentlyTo()).isEmpty());
	}

	@Test
	void directResponseIsNotAMove() {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody("<rss/>")));

		FetchResult result = fetcher.fetch(url("/feed.rss"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Fetched.class,
				fetched -> assertThat(fetched.movedPermanentlyTo()).isEmpty());
	}

	@Test
	void notModifiedAfterPermanentRedirectStillReportsTheMove() {
		server.stubFor(get("/old.rss").willReturn(aResponse().withStatus(301).withHeader("Location", "/new.rss")));
		server.stubFor(get("/new.rss").willReturn(aResponse().withStatus(304)));

		FetchResult result = fetcher.fetch(url("/old.rss"), new ConditionalHeaders("\"v1\"", null));

		assertThat(result).isEqualTo(new NotModified(ConditionalHeaders.NONE, Optional.of(url("/new.rss"))));
	}

	@Test
	void sendsLastModifiedAsReceived() {
		server.stubFor(get("/feed.xml").withHeader("If-Modified-Since", equalTo("Sun, 06 Dec 2026 10:00:00 GMT"))
			.willReturn(aResponse().withStatus(304)));

		FetchResult result = fetcher.fetch(url("/feed.xml"), new ConditionalHeaders(null, "Sun, 06 Dec 2026 10:00:00 GMT"));

		assertThat(result).isInstanceOf(NotModified.class);
		server.verify(getRequestedFor(urlEqualTo("/feed.xml")).withHeader("If-None-Match", absent()));
	}

	@Test
	void reportsValidatorsSentWithNotModified() {
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(304).withHeader("ETag", "\"v2\"")));

		FetchResult result = fetcher.fetch(url("/feed.xml"), new ConditionalHeaders("\"v1\"", null));

		assertThat(result).isEqualTo(new NotModified(new ConditionalHeaders("\"v2\"", null), Optional.empty()));
	}

	@Test
	void resolvesQueryOnlyRedirectAgainstCurrentPath() {
		server.stubFor(get("/feeds/main.xml").willReturn(aResponse().withStatus(302).withHeader("Location", "?page=2")));
		server.stubFor(get("/feeds/main.xml?page=2").willReturn(aResponse().withStatus(200).withBody("<rss/>")));

		assertThat(fetcher.fetch(url("/feeds/main.xml"), ConditionalHeaders.NONE)).isInstanceOf(Fetched.class);
	}

	@Test
	void rejectsUrlWithUserInfo() {
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(200).withBody("<rss/>")));

		FetchResult result = fetcher.fetch(URI.create(server.baseUrl().replace("://", "://user:secret@") + "/feed.xml"),
				ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).doesNotContain("secret"));
		server.verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void slowNameResolutionCountsAgainstTotalTimeout() {
		HostResolver slow = host -> {
			try {
				Thread.sleep(3000);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			return java.net.InetAddress.getAllByName(host);
		};
		FeedFetcher quick = new FeedFetcher(LOOPBACK_ALLOWED, Clock.systemUTC(),
				new FetchLimits(Duration.ofSeconds(5), Duration.ofMillis(500), 1024 * 1024, 5), slow);
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(200).withBody("<rss/>")));

		long started = System.nanoTime();
		FetchResult result = quick.fetch(url("/feed.xml"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).contains("timeout"));
		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2000));
		server.verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void reportsUriOfTheFinalResponse() {
		server.stubFor(get("/blog").willReturn(aResponse().withStatus(301).withHeader("Location", "/blog/")));
		server.stubFor(get("/blog/").willReturn(aResponse().withStatus(200).withBody("<html/>")));

		assertThat(fetcher.fetch(url("/blog"), ConditionalHeaders.NONE))
			.isInstanceOfSatisfying(Fetched.class, fetched -> assertThat(fetched.uri()).isEqualTo(url("/blog/")));
	}

	@Test
	void followsUpToFiveRedirects() {
		for (int i = 0; i < 5; i++) {
			server.stubFor(get("/r" + i).willReturn(aResponse().withStatus(i % 2 == 0 ? 301 : 302).withHeader("Location", "/r" + (i + 1))));
		}
		server.stubFor(get("/r5").willReturn(aResponse().withStatus(200).withBody("<rss/>")));

		assertThat(fetcher.fetch(url("/r0"), ConditionalHeaders.NONE)).isInstanceOf(Fetched.class);
	}

	@Test
	void sharedBudgetCountsEveryRequestIncludingRedirects() {
		for (int i = 0; i < 3; i++) {
			server.stubFor(get("/b" + i).willReturn(aResponse().withStatus(302).withHeader("Location", "/b" + (i + 1))));
		}
		RequestBudget budget = RequestBudget.of(2);

		FetchResult result = fetcher.fetch(url("/b0"), ConditionalHeaders.NONE, budget);

		assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).startsWith("request budget exhausted"));
		assertThat(server.getAllServeEvents()).hasSize(2);
		assertThat(fetcher.fetch(url("/b0"), ConditionalHeaders.NONE, budget)).isInstanceOf(Failed.class);
		assertThat(server.getAllServeEvents()).hasSize(2);
	}

	@Test
	void stopsAfterFiveRedirects() {
		for (int i = 0; i < 6; i++) {
			server.stubFor(get("/r" + i).willReturn(aResponse().withStatus(307).withHeader("Location", "/r" + (i + 1))));
		}
		server.stubFor(get("/r6").willReturn(aResponse().withStatus(200).withBody("<rss/>")));

		assertThat(fetcher.fetch(url("/r0"), ConditionalHeaders.NONE)).isInstanceOf(Failed.class);
		server.verify(0, getRequestedFor(urlEqualTo("/r6")));
	}

	@Test
	void rejectsRedirectToPrivateAddress() {
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(302).withHeader("Location", "http://169.254.169.254/latest/meta-data")));

		FetchResult result = fetcher.fetch(url("/feed.xml"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).contains("blocked address"));
	}

	@Test
	void rejectsRedirectToNonHttpScheme() {
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(301).withHeader("Location", "file:///etc/passwd")));

		FetchResult result = fetcher.fetch(url("/feed.xml"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).contains("unsupported scheme"));
	}

	@Test
	void defaultPolicyNeverContactsLoopback() {
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(200).withBody("<rss/>")));
		FeedFetcher production = new FeedFetcher(AddressPolicy.publicOnly(), Clock.systemUTC());

		FetchResult result = production.fetch(url("/feed.xml"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).contains("blocked address"));
		server.verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void rejectsNonHttpSchemeWithoutRequest() {
		assertThat(fetcher.fetch(URI.create("ftp://example.com/feed.xml"), ConditionalHeaders.NONE)).isInstanceOf(Failed.class);
		assertThat(fetcher.fetch(URI.create("file:///etc/passwd"), ConditionalHeaders.NONE)).isInstanceOf(Failed.class);
	}

	@Test
	void abortsBodyLargerThanLimit() {
		FeedFetcher small = new FeedFetcher(LOOPBACK_ALLOWED, Clock.systemUTC(),
				new FetchLimits(Duration.ofSeconds(5), Duration.ofSeconds(15), 1024, 5), HostResolver.SYSTEM);
		server.stubFor(get("/exact.xml").willReturn(aResponse().withStatus(200).withBody("a".repeat(1024))));
		server.stubFor(get("/big.xml").willReturn(aResponse().withStatus(200).withBody("a".repeat(1025))));

		assertThat(small.fetch(url("/exact.xml"), ConditionalHeaders.NONE)).isInstanceOf(Fetched.class);
		assertThat(small.fetch(url("/big.xml"), ConditionalHeaders.NONE)).isInstanceOf(Failed.class);
	}

	@Test
	void abortsWhenWholeExchangeExceedsTotalTimeout() {
		FeedFetcher quick = new FeedFetcher(LOOPBACK_ALLOWED, Clock.systemUTC(),
				new FetchLimits(Duration.ofSeconds(5), Duration.ofMillis(500), 1024 * 1024, 5), HostResolver.SYSTEM);
		server.stubFor(get("/slow.xml").willReturn(aResponse().withStatus(200).withBody("a".repeat(1000)).withChunkedDribbleDelay(10, 3000)));

		long started = System.nanoTime();
		FetchResult result = quick.fetch(url("/slow.xml"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).contains("timeout"));
		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2000));
	}

	@Test
	void reportsRetryAfterSecondsOn429() {
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(429).withHeader("Retry-After", "120")));

		assertThat(fetcher.fetch(url("/feed.xml"), ConditionalHeaders.NONE))
			.isEqualTo(new Failed("HTTP 429", java.util.Optional.of(Duration.ofSeconds(120))));
	}

	@Test
	void reportsRetryAfterDateOn503() {
		String inTenMinutes = DateTimeFormatter.RFC_1123_DATE_TIME.format(NOW.plusSeconds(600).atZone(ZoneOffset.UTC));
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(503).withHeader("Retry-After", inTenMinutes)));

		assertThat(fetcher.fetch(url("/feed.xml"), ConditionalHeaders.NONE))
			.isEqualTo(new Failed("HTTP 503", java.util.Optional.of(Duration.ofMinutes(10))));
	}

	@Test
	void failureReasonOmitsQuery() {
		server.stubFor(get(urlEqualTo("/feed.xml?token=secret")).willReturn(aResponse().withFixedDelay(2000)));
		FeedFetcher quick = new FeedFetcher(LOOPBACK_ALLOWED, Clock.systemUTC(),
				new FetchLimits(Duration.ofSeconds(5), Duration.ofMillis(300), 1024, 5), HostResolver.SYSTEM);

		FetchResult result = quick.fetch(url("/feed.xml?token=secret"), ConditionalHeaders.NONE);

		assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.reason()).doesNotContain("secret"));
	}

	@Test
	void reportsServerErrorWithoutRetryAfter() {
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(500).withHeader("Retry-After", "120")));

		assertThat(fetcher.fetch(url("/feed.xml"), ConditionalHeaders.NONE))
			.isEqualTo(new Failed("HTTP 500", java.util.Optional.empty()));
	}

	URI url(String path) {
		return URI.create(server.baseUrl() + path);
	}

}
