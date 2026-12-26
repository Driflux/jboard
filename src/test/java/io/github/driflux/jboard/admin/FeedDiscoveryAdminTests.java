package io.github.driflux.jboard.admin;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.driflux.jboard.TestcontainersConfiguration;
import io.github.driflux.jboard.collector.LoopbackAllowedConfiguration;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.util.Map;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@Import({ TestcontainersConfiguration.class, LoopbackAllowedConfiguration.class })
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class FeedDiscoveryAdminTests {

	static final String BLOG_PAGE = """
			<!DOCTYPE html><html><head><title>AWS 아키텍처 블로그</title>
			<link rel="alternate" type="application/rss+xml" title="RSS" href="feed.xml">
			<link rel="alternate" type="application/atom+xml" href="/missing.atom">
			</head><body>글 목록</body></html>""";

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	AdminSession admin;

	@BeforeEach
	void setUp() throws Exception {
		jdbc.sql("DELETE FROM item_tag").update();
		jdbc.sql("DELETE FROM item").update();
		jdbc.sql("DELETE FROM tag_rule").update();
		jdbc.sql("DELETE FROM tag").update();
		jdbc.sql("DELETE FROM source").update();
		jdbc.sql("DELETE FROM category").update();
		admin = new AdminSession(port).loggedIn();
	}

	@Test
	void blogUrlToRegisteredSourceToCollectedAndTaggedItems() throws Exception {
		server.stubFor(get("/blog").willReturn(aResponse().withStatus(301).withHeader("Location", "/blog/")));
		server.stubFor(get("/blog/").willReturn(aResponse().withStatus(200).withHeader("Content-Type", "text/html").withBody(BLOG_PAGE)));
		server.stubFor(get("/blog/feed.xml").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));
		server.stubFor(get("/missing.atom").willReturn(aResponse().withStatus(404)));
		admin.submit("/admin/tag-rules", "form.rule-form", Map.of("keyword", "zero operator", "tag", "security"));

		Document found = Jsoup.parse(discover(server.baseUrl() + "/blog").body());
		assertThat(found.select(".discover-form [role=status]").text()).startsWith("피드 1개를 찾았습니다.");
		assertThat(found.select("#feedUrl").val()).isEqualTo(server.baseUrl() + "/blog/feed.xml");
		assertThat(found.select("#siteUrl").val()).isEqualTo(server.baseUrl() + "/blog");
		assertThat(found.select("#feed-candidates option").eachAttr("value")).containsExactly(server.baseUrl() + "/blog/feed.xml");

		HttpResponse<String> registered = admin.post("/admin/sources", Map.of("_csrf", found.select("form.source-form input[name=_csrf]").val(),
				"name", "AWS 아키텍처", "siteUrl", found.select("#siteUrl").val(), "feedUrl", found.select("#feedUrl").val(), "category", "cloud"));
		assertThat(registered.statusCode()).isEqualTo(302);
		admin.submit("/admin/sources", "form[action$=/collect]", Map.of());

		assertThat(admin.page("/admin/sources").select("[role=status]").text()).isEqualTo("수집했습니다. 새 글 2개.");
		assertThat(jdbc.sql("SELECT i.title FROM item i JOIN item_tag it ON it.item_id = i.id JOIN tag t ON t.id = it.tag_id WHERE t.name = 'security'")
			.query(String.class)
			.list()).containsExactly("How Bee implemented Zero Operator Access for personal AI on AWS");
		Document publicPage = new AdminSession(port).page("/");
		assertThat(publicPage.select(".tag-list a").eachText()).containsExactly("security");
	}

	@Test
	void wholeDiscoverySendsAtMostFiveRequestsCountingRedirects() throws Exception {
		server.stubFor(get("/blog").willReturn(aResponse().withStatus(301).withHeader("Location", "/blog/")));
		server.stubFor(get("/blog/").willReturn(aResponse().withStatus(200).withBody("""
				<link rel="alternate" type="application/rss+xml" href="/a">
				<link rel="alternate" type="application/rss+xml" href="/b">
				<link rel="alternate" type="application/rss+xml" href="/c">""")));
		for (String candidate : new String[] { "a", "b", "c" }) {
			server.stubFor(get("/" + candidate).willReturn(aResponse().withStatus(301).withHeader("Location", "/" + candidate + ".rss")));
			server.stubFor(get("/" + candidate + ".rss").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));
		}

		Document found = Jsoup.parse(discover(server.baseUrl() + "/blog").body());

		assertThat(found.select("#feed-candidates option").eachAttr("value")).containsExactly(server.baseUrl() + "/a");
		assertThat(server.getAllServeEvents()).hasSize(5);
	}

	@Test
	void feedUrlEnteredDirectlyIsItsOwnCandidate() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));

		Document found = Jsoup.parse(discover(server.baseUrl() + "/feed.rss").body());

		assertThat(found.select("#feedUrl").val()).isEqualTo(server.baseUrl() + "/feed.rss");
	}

	@Test
	void pageWithoutFeedLinksExplainsAndKeepsAddress() throws Exception {
		server.stubFor(get("/plain").willReturn(aResponse().withStatus(200).withBody("<html><head><title>x</title></head></html>")));

		Document page = Jsoup.parse(discover(server.baseUrl() + "/plain").body());

		assertThat(page.select("#discover-error[role=alert]").text()).contains("피드 링크를 찾지 못했습니다");
		assertThat(page.select("#discover-url").val()).isEqualTo(server.baseUrl() + "/plain");
		assertThat(page.select("#feedUrl").val()).isEmpty();
	}

	@Test
	void feedLinkThatFailsToFetchReportsItsReason() throws Exception {
		server.stubFor(get("/blog").willReturn(aResponse().withStatus(200)
			.withBody("<link rel=\"alternate\" type=\"application/rss+xml\" href=\"/feed.xml\">")));
		server.stubFor(get("/feed.xml").willReturn(aResponse().withStatus(503)));

		Document page = Jsoup.parse(discover(server.baseUrl() + "/blog").body());

		assertThat(page.select("#discover-error[role=alert]").text())
			.isEqualTo("피드 링크를 찾았지만 피드로 확인하지 못했습니다: " + server.baseUrl() + "/feed.xml (HTTP 503). 피드 주소를 직접 입력하세요.");
		assertThat(page.select("#feedUrl").val()).isEmpty();
	}

	@Test
	void feedLinksThatAreNotFeedsOrExceedTheBudgetReportEachReason() throws Exception {
		server.stubFor(get("/blog").willReturn(aResponse().withStatus(200).withBody("""
				<link rel="alternate" type="application/rss+xml" href="/page.html">
				<link rel="alternate" type="application/rss+xml" href="/a">
				<link rel="alternate" type="application/rss+xml" href="/c">""")));
		server.stubFor(get("/page.html").willReturn(aResponse().withStatus(200).withBody("<html><body>not a feed</body></html>")));
		server.stubFor(get("/a").willReturn(aResponse().withStatus(301).withHeader("Location", "/a1")));
		server.stubFor(get("/a1").willReturn(aResponse().withStatus(301).withHeader("Location", "/a2")));
		server.stubFor(get("/a2").willReturn(aResponse().withStatus(301).withHeader("Location", "/a3")));

		Document page = Jsoup.parse(discover(server.baseUrl() + "/blog").body());

		String base = server.baseUrl();
		assertThat(page.select("#discover-error").text()).isEqualTo("피드 링크를 찾았지만 피드로 확인하지 못했습니다: " + base
				+ "/page.html (RSS·Atom으로 읽을 수 없음), " + base + "/a (request budget exhausted: localhost), " + base
				+ "/c (요청 한도를 다 써서 확인하지 않음). 피드 주소를 직접 입력하세요.");
		assertThat(server.getAllServeEvents()).hasSize(5);
	}

	@Test
	void unreachablePageReportsFetchFailure() throws Exception {
		server.stubFor(get("/gone").willReturn(aResponse().withStatus(410)));

		Document page = Jsoup.parse(discover(server.baseUrl() + "/gone").body());

		assertThat(page.select("#discover-error").text()).isEqualTo("페이지를 가져오지 못했습니다: HTTP 410");
	}

	@Test
	void anonymousVisitorWithValidCsrfTokenCannotTriggerDiscovery() throws Exception {
		AdminSession anonymous = new AdminSession(port);
		String csrf = anonymous.page("/admin/login").select("form.stacked input[name=_csrf]").val();

		HttpResponse<String> response = anonymous.post("/admin/sources/discover", Map.of("_csrf", csrf, "url", server.baseUrl()));

		assertThat(csrf).isNotBlank();
		assertThat(response.statusCode()).isEqualTo(302);
		assertThat(response.headers().firstValue("Location")).hasValueSatisfying(l -> assertThat(l).endsWith("/admin/login"));
		assertThat(server.getAllServeEvents()).isEmpty();
	}

	HttpResponse<String> discover(String url) throws Exception {
		HttpResponse<String> response = admin.submit("/admin/sources/new", "form.discover-form", Map.of("url", url));
		assertThat(response.statusCode()).isEqualTo(200);
		return response;
	}

	static byte[] fixture(String name) throws Exception {
		try (InputStream in = FeedDiscoveryAdminTests.class.getResourceAsStream("/feeds/" + name)) {
			return in.readAllBytes();
		}
	}

}
