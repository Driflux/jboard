package io.github.driflux.jboard;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMetrics
class MonitoringProvisioningTests {

	static final Path DASHBOARD = Path.of("monitoring/grafana/dashboards/jboard.json");

	static final Path ALERTS = Path.of("monitoring/grafana/provisioning/alerting/jboard.yaml");

	static final Path PROMETHEUS = Path.of("monitoring/prometheus/prometheus.yml");

	static final Path APPLICATION_PROPERTIES = Path.of("src/main/resources/application.properties");

	static final Pattern GROUPING = Pattern.compile("\\b(?:by|without)\\s*\\([^)]*\\)");

	static final Pattern SELECTOR = Pattern.compile("(?<![a-zA-Z0-9_:.])([a-zA-Z_:][a-zA-Z0-9_:]*+)(?:\\{([^}]*)})?(?!\\s*\\()");

	static final Pattern LABEL_MATCHER = Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)\\s*(=~|!~|!=|=)\\s*\"([^\"]*)\"");

	static final Set<String> PROMQL_KEYWORDS = Set.of("or", "and", "unless", "on", "ignoring", "group_left", "group_right",
			"bool", "offset");

	static final Set<String> PROMETHEUS_GENERATED = Set.of("up");

	@LocalServerPort
	int port;

	@LocalManagementPort
	int managementPort;

	@Test
	void everyMetricTheDashboardAndAlertsQueryIsExportedByTheApp() throws Exception {
		HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/")).build(),
				HttpResponse.BodyHandlers.discarding());
		System.gc();
		String scrape = HttpClient.newHttpClient()
			.send(HttpRequest.newBuilder(URI.create("http://localhost:" + managementPort + "/actuator/prometheus")).build(),
					HttpResponse.BodyHandlers.ofString())
			.body();

		Set<String> queried = new TreeSet<>();
		queriedSelectors().forEach(selector -> queried.add(selector[0]));
		queried.removeAll(PROMETHEUS_GENERATED);

		assertThat(queried).contains("jboard_collect_seconds_count", "jboard_items_new_total", "http_server_requests_seconds_bucket",
				"jvm_memory_used_bytes", "hikaricp_connections_active");
		assertThat(queried).allSatisfy(metric -> assertThat(scrape).as(metric).containsPattern("(?m)^" + metric + "[{ ]"));
	}

	@Test
	void prometheusScrapesTheManagementPortUnderTheJobTheQueriesSelect() throws Exception {
		Map<String, Object> config = new Yaml().load(Files.readString(PROMETHEUS));
		@SuppressWarnings("unchecked")
		Map<String, Object> job = ((List<Map<String, Object>>) config.get("scrape_configs")).getFirst();
		@SuppressWarnings("unchecked")
		List<String> targets = (List<String>) ((List<Map<String, Object>>) job.get("static_configs")).getFirst().get("targets");

		Properties application = new Properties();
		try (var reader = Files.newBufferedReader(APPLICATION_PROPERTIES)) {
			application.load(reader);
		}

		assertThat(job.get("metrics_path")).isEqualTo("/actuator/prometheus");
		assertThat(targets).containsExactly("app:" + application.getProperty("management.server.port"));
		assertThat(queriedSelectors()).allSatisfy(selector -> assertThat(labelMatchers(selector[1])).as(selector[0])
			.contains("job=\"" + job.get("job_name") + "\""));
	}

	List<String[]> queriedSelectors() throws Exception {
		JsonNode dashboard = JsonMapper.builder().build().readTree(Files.readString(DASHBOARD));
		List<String> expressions = new ArrayList<>(dashboard.findValuesAsString("expr"));
		Matcher alertExpr = Pattern.compile("expr: (.+)").matcher(Files.readString(ALERTS));
		int alertExpressions = 0;
		while (alertExpr.find()) {
			expressions.add(alertExpr.group(1));
			alertExpressions++;
		}
		assertThat(alertExpressions).as(ALERTS.toString()).isPositive();
		List<String[]> selectors = new ArrayList<>();
		for (String expression : expressions) {
			Matcher matcher = SELECTOR.matcher(GROUPING.matcher(expression).replaceAll(""));
			while (matcher.find()) {
				if (!PROMQL_KEYWORDS.contains(matcher.group(1))) {
					selectors.add(new String[] { matcher.group(1), Objects.requireNonNullElse(matcher.group(2), "") });
				}
			}
		}
		assertThat(selectors).isNotEmpty();
		return selectors;
	}

	static List<String> labelMatchers(String labels) {
		List<String> matchers = new ArrayList<>();
		Matcher matcher = LABEL_MATCHER.matcher(labels);
		while (matcher.find()) {
			matchers.add(matcher.group(1) + matcher.group(2) + "\"" + matcher.group(3) + "\"");
		}
		return matchers;
	}

}
