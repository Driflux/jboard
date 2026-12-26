package io.github.driflux.jboard;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.driflux.jboard.collector.FeedCollector;
import io.github.driflux.jboard.collector.LoopbackAllowedConfiguration;
import io.github.driflux.jboard.source.Category;
import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.source.SourceType;
import jakarta.persistence.EntityManager;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@Import({ TestcontainersConfiguration.class, LoopbackAllowedConfiguration.class })
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMetrics
class MetricsEndpointTests {

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@LocalServerPort
	int port;

	@LocalManagementPort
	int managementPort;

	@Autowired
	FeedCollector collector;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	EntityManager entityManager;

	@Autowired
	TransactionTemplate transactions;

	@BeforeEach
	void setUp() {
		jdbc.sql("DELETE FROM item_tag").update();
		jdbc.sql("DELETE FROM item").update();
		jdbc.sql("DELETE FROM tag_rule").update();
		jdbc.sql("DELETE FROM tag").update();
		jdbc.sql("DELETE FROM source").update();
		jdbc.sql("DELETE FROM category").update();
	}

	@Test
	void collectionOutcomesDurationsAndNewItemsAreExported() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withHeader("ETag", "\"v1\"").withBody(fixture())));
		server.stubFor(get("/gone.rss").willReturn(aResponse().withStatus(404)));
		long feed = dueSource("/feed.rss");
		long gone = dueSource("/gone.rss");
		String before = scrape();

		collector.collectIfDue(feed);
		collector.collectIfDue(gone);
		jdbc.sql("UPDATE source SET next_fetch_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND").update();
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(304)));
		collector.collectIfDue(feed);
		String after = scrape();

		assertThat(delta(before, after, "jboard_collect_seconds_count", "outcome=\"fetched\"")).isEqualTo(1);
		assertThat(delta(before, after, "jboard_collect_seconds_count", "outcome=\"not_modified\"")).isEqualTo(1);
		assertThat(delta(before, after, "jboard_collect_seconds_count", "outcome=\"failed\"")).isEqualTo(1);
		assertThat(delta(before, after, "jboard_items_new_total", "")).isEqualTo(2);
		assertThat(after).contains("jboard_collect_seconds_bucket{");
	}

	@Test
	void httpLatencyHistogramJvmAndConnectionPoolAreExported() throws Exception {
		HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/")).build(),
				HttpResponse.BodyHandlers.discarding());

		String metrics = scrape();

		assertThat(metrics.lines()).anySatisfy(line -> assertThat(line).startsWith("http_server_requests_seconds_bucket{").contains("uri=\"/\""));
		assertThat(metrics).contains("jvm_memory_used_bytes{").contains("jvm_threads_live_threads");
		assertThat(metrics).contains("hikaricp_connections_active{").contains("hikaricp_connections_pending{");
	}

	@Test
	void prometheusIsServedOnlyOnTheManagementPort() throws Exception {
		HttpResponse<String> publicPort = HttpClient.newHttpClient()
			.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus")).build(),
					HttpResponse.BodyHandlers.ofString());

		assertThat(scrape()).contains("jboard_collect_seconds_count");
		assertThat(publicPort.statusCode()).isEqualTo(404);
	}

	String scrape() throws Exception {
		HttpResponse<String> response = HttpClient.newHttpClient()
			.send(HttpRequest.newBuilder(URI.create("http://localhost:" + managementPort + "/actuator/prometheus")).build(),
					HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(200);
		return response.body();
	}

	static double delta(String before, String after, String metric, String label) {
		return value(after, metric, label) - value(before, metric, label);
	}

	static double value(String scrape, String metric, String label) {
		Matcher matcher = Pattern.compile("^" + metric + "(\\{[^}]*\\})? (\\S+)$", Pattern.MULTILINE).matcher(scrape);
		double sum = 0;
		boolean found = false;
		while (matcher.find()) {
			if (matcher.group(1) == null ? label.isEmpty() : matcher.group(1).contains(label)) {
				sum += Double.parseDouble(matcher.group(2));
				found = true;
			}
		}
		assertThat(found).as(metric + " " + label).isTrue();
		return sum;
	}

	long dueSource(String path) {
		return transactions.execute(status -> {
			Category category = entityManager.createQuery("SELECT c FROM Category c", Category.class)
				.getResultStream()
				.findFirst()
				.orElseGet(() -> {
					Category created = new Category("cloud");
					entityManager.persist(created);
					return created;
				});
			Source source = new Source(SourceType.RSS, path, server.baseUrl(), server.baseUrl() + path, category,
					Instant.now().minusSeconds(1));
			entityManager.persist(source);
			return source.getId();
		});
	}

	static byte[] fixture() throws Exception {
		try (InputStream in = MetricsEndpointTests.class.getResourceAsStream("/feeds/aws-architecture-blog.rss")) {
			return in.readAllBytes();
		}
	}

}
