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
import java.util.List;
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
class TagRuleAdminTests {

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
	void addedRuleIsListedWithNewTag() throws Exception {
		HttpResponse<String> response = addRule("zero operator", "security");

		assertThat(response.statusCode()).isEqualTo(302);
		Document page = admin.page("/admin/tag-rules");
		assertThat(page.select("tr[data-rule-id] th").eachText()).containsExactly("zero operator");
		assertThat(page.select("tr[data-rule-id] td").first().text()).isEqualTo("security");
		assertThat(page.select("#tag-options option").eachAttr("value")).containsExactly("security");
	}

	@Test
	void tagNameDifferingOnlyInCaseReusesExistingTag() throws Exception {
		addRule("Kafka", "Kafka");

		addRule("consumer lag", "kafka");

		Document page = admin.page("/admin/tag-rules");
		assertThat(page.select("[role=status]").text()).isEqualTo("‘consumer lag’ 키워드 규칙을 추가했습니다. 다음 수집부터 적용됩니다.");
		assertThat(page.select("tr[data-rule-id] td:eq(1)").eachText()).containsExactly("Kafka", "Kafka");
		assertThat(jdbc.sql("SELECT name FROM tag").query(String.class).list()).containsExactly("Kafka");
	}

	@Test
	void sameKeywordIgnoringCaseForSameTagIsRejected() throws Exception {
		addRule("Kafka", "kafka");

		HttpResponse<String> response = addRule("KAFKA", "kafka");

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(Jsoup.parse(response.body()).select("#keyword-error").text()).isEqualTo("같은 키워드와 태그의 규칙이 이미 있습니다.");
		assertThat(jdbc.sql("SELECT COUNT(*) FROM tag_rule").query(Integer.class).single()).isEqualTo(1);
	}

	@Test
	void blankInputIsShownBackWithFieldErrors() throws Exception {
		HttpResponse<String> response = addRule(" ", "kafka");

		assertThat(response.statusCode()).isEqualTo(200);
		Document page = Jsoup.parse(response.body());
		assertThat(page.select("#keyword[aria-invalid=true][aria-describedby=keyword-error]")).hasSize(1);
		assertThat(page.select("#tag").val()).isEqualTo("kafka");
	}

	@Test
	void ruleAppliesFromNextCollectionAndDeletingKeepsAppliedTags() throws Exception {
		server.stubFor(get("/feed.rss").willReturn(aResponse().withStatus(200).withBody(fixture("aws-architecture-blog.rss"))));
		addRule("ZERO OPERATOR", "security");
		admin.submit("/admin/sources/new", "form.source-form",
				Map.of("name", "AWS", "siteUrl", server.baseUrl(), "feedUrl", server.baseUrl() + "/feed.rss", "category", "cloud"));
		admin.submit("/admin/sources", "form[action$=/collect]", Map.of());

		assertThat(taggedTitles()).containsExactly("How Bee implemented Zero Operator Access for personal AI on AWS");

		HttpResponse<String> deleted = admin.submit("/admin/tag-rules", "tr[data-rule-id] form", Map.of());

		assertThat(deleted.statusCode()).isEqualTo(302);
		assertThat(jdbc.sql("SELECT COUNT(*) FROM tag_rule").query(Integer.class).single()).isZero();
		assertThat(taggedTitles()).hasSize(1);
		assertThat(jdbc.sql("SELECT name FROM tag").query(String.class).list()).containsExactly("security");
	}

	@Test
	void deletingOneRuleKeepsOtherRuleWithSameKeyword() throws Exception {
		addRule("kafka", "messaging");
		addRule("kafka", "streaming");
		long messagingRule = jdbc.sql("SELECT r.id FROM tag_rule r JOIN tag t ON t.id = r.tag_id WHERE t.name = 'messaging'")
			.query(Long.class)
			.single();

		HttpResponse<String> deleted = admin.submit("/admin/tag-rules", "tr[data-rule-id=" + messagingRule + "] form", Map.of());

		assertThat(deleted.statusCode()).isEqualTo(302);
		Document page = admin.page("/admin/tag-rules");
		assertThat(page.select("tr[data-rule-id] th").eachText()).containsExactly("kafka");
		assertThat(page.select("tr[data-rule-id] td:eq(1)").eachText()).containsExactly("streaming");
	}

	@Test
	void anonymousVisitorCannotManageRules() throws Exception {
		AdminSession anonymous = new AdminSession(port);

		assertThat(anonymous.get("/admin/tag-rules").statusCode()).isEqualTo(302);
		assertThat(anonymous.post("/admin/tag-rules", Map.of("keyword", "x", "tag", "y")).statusCode()).isEqualTo(403);
	}

	@Test
	void anonymousVisitorWithValidCsrfTokenIsSentToLogin() throws Exception {
		addRule("kafka", "kafka");
		long ruleId = jdbc.sql("SELECT id FROM tag_rule").query(Long.class).single();
		AdminSession anonymous = new AdminSession(port);
		String csrf = anonymous.page("/admin/login").select("input[name=_csrf]").val();

		HttpResponse<String> add = anonymous.post("/admin/tag-rules", Map.of("_csrf", csrf, "keyword", "x", "tag", "y"));
		HttpResponse<String> delete = anonymous.post("/admin/tag-rules/" + ruleId + "/delete", Map.of("_csrf", csrf));

		for (HttpResponse<String> response : List.of(add, delete)) {
			assertThat(response.statusCode()).isEqualTo(302);
			assertThat(response.headers().firstValue("Location")).hasValueSatisfying(location -> assertThat(location).endsWith("/admin/login"));
		}
		assertThat(jdbc.sql("SELECT keyword FROM tag_rule").query(String.class).list()).containsExactly("kafka");
	}

	HttpResponse<String> addRule(String keyword, String tag) throws Exception {
		return admin.submit("/admin/tag-rules", "form.rule-form", Map.of("keyword", keyword, "tag", tag));
	}

	List<String> taggedTitles() {
		return jdbc.sql("SELECT i.title FROM item i JOIN item_tag it ON it.item_id = i.id").query(String.class).list();
	}

	static byte[] fixture(String name) throws Exception {
		try (InputStream in = TagRuleAdminTests.class.getResourceAsStream("/feeds/" + name)) {
			return in.readAllBytes();
		}
	}

}
