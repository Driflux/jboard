package io.github.driflux.jboard.reader;

import static io.github.driflux.jboard.reader.ReaderFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.driflux.jboard.TestcontainersConfiguration;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.stream.IntStream;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ReaderPageTests {

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	ReaderFixtures fixtures;

	long backend;

	long source;

	@BeforeEach
	void setUp() {
		fixtures = new ReaderFixtures(jdbc);
		fixtures.clear();
		backend = fixtures.category("backend");
		source = fixtures.source("백엔드 블로그", backend);
	}

	@Test
	void pageHasLandmarksLabelledSearchAndSkipLink() throws Exception {
		fixtures.item(source, "스프링 트랜잭션", null, NOW);

		Document page = get("/");

		assertThat(page.select("html").attr("lang")).isEqualTo("ko");
		assertThat(page.select("a.skip-link").attr("href")).isEqualTo("#feed");
		assertThat(page.select("nav[aria-label]")).hasSize(1);
		assertThat(page.select("main#feed")).hasSize(1);
		assertThat(page.select("aside#preview[aria-labelledby=preview-heading]")).hasSize(1);
		Element search = page.selectFirst("form[role=search]");
		assertThat(search.select("label[for=q]")).hasSize(1);
		assertThat(search.select("input#q[name=q]")).hasSize(1);
		assertThat(search.select("button[type=submit]")).hasSize(1);
		assertThat(page.select("h1").text()).isEqualTo("최신 글");
	}

	@Test
	void everyControlIsANativeFocusableElement() throws Exception {
		long item = fixtures.item(source, "스프링 트랜잭션", "요약", NOW);
		fixtures.tagItem(item, fixtures.tag("spring"));
		IntStream.range(0, ItemFeed.PAGE_SIZE).forEach(n -> fixtures.item(source, "글 " + n, null, NOW.minusSeconds(n + 1)));

		Document page = get("/?item=" + item);

		assertThat(page.select("[onclick], [onkeydown], [onkeyup], [onkeypress]")).isEmpty();
		assertThat(page.select("[tabindex]")).allSatisfy(element -> assertThat(element.attr("tabindex")).isEqualTo("-1"));
		assertThat(page.select("a:not([href])")).isEmpty();
		assertThat(page.select(".more a[href]")).hasSize(1);
		assertThat(page.select("#preview a.original[href]")).hasSize(1);
	}

	@Test
	void koreanSearchShowsOnlyMatchingItems() throws Exception {
		fixtures.item(source, "쿠버네티스 운영 가이드", null, NOW);
		fixtures.item(source, "카프카 컨슈머 지연", null, NOW.minusSeconds(60));

		Document page = get("/?q=" + encode("쿠버네티스"));

		assertThat(titles(page)).containsExactly("쿠버네티스 운영 가이드");
		assertThat(page.select("h1").text()).isEqualTo("‘쿠버네티스’ 검색 결과");
		assertThat(page.select("input#q").val()).isEqualTo("쿠버네티스");
	}

	@Test
	void tooShortSearchExplainsInsteadOfListing() throws Exception {
		fixtures.item(source, "가나다", null, NOW);

		Document page = get("/?q=" + encode("가"));

		assertThat(titles(page)).isEmpty();
		assertThat(page.select(".notice").text()).contains("두 글자 이상");
	}

	@Test
	void feedValuesAreEscaped() throws Exception {
		long item = fixtures.item(source, "<script>alert(1)</script>", "<img src=x onerror=alert(1)>", NOW);

		Document page = get("/?item=" + item);

		assertThat(page.select("script:not([src=/js/reader.js])")).isEmpty();
		assertThat(page.select("img")).isEmpty();
		assertThat(page.select("#preview h3").text()).isEqualTo("<script>alert(1)</script>");
		assertThat(page.select("#preview .summary").text()).isEqualTo("<img src=x onerror=alert(1)>");
	}

	@Test
	void moreLinkContinuesFromCursorAndKeepsFilters() throws Exception {
		IntStream.range(0, ItemFeed.PAGE_SIZE + 1).forEach(n -> fixtures.item(source, "카프카 글 " + n, null, NOW.minusSeconds(n)));
		fixtures.item(source, "다른 주제", null, NOW.minusSeconds(100));

		Document first = get("/?q=" + encode("카프카"));
		String moreUrl = first.select(".more a").attr("href");
		Document second = get(moreUrl);

		assertThat(titles(first)).hasSize(ItemFeed.PAGE_SIZE);
		assertThat(moreUrl).contains("q=%EC%B9%B4%ED%94%84%EC%B9%B4").contains("cursor=");
		assertThat(titles(second)).containsExactly("카프카 글 " + ItemFeed.PAGE_SIZE);
		assertThat(second.select(".more")).isEmpty();
	}

	@Test
	void titleLinksOfferPreviewOnWideAndOriginalOnNarrowScreens() throws Exception {
		long item = fixtures.item(source, "스프링 트랜잭션", "전파 속성 정리", NOW);
		fixtures.tagItem(item, fixtures.tag("spring"));

		Document list = get("/");
		Element title = list.selectFirst(".item-title");
		Document preview = get(title.select("a.to-preview").attr("href"));

		assertThat(title.select("a.to-preview").attr("href")).isEqualTo("/?item=" + item + "#preview");
		assertThat(title.select("a.to-original").attr("href")).startsWith("https://example.com/posts/");
		assertThat(preview.select("#preview h3").text()).isEqualTo("스프링 트랜잭션");
		assertThat(preview.select("#preview .summary").text()).isEqualTo("전파 속성 정리");
		assertThat(preview.select("#preview .tag-list li").eachText()).containsExactly("spring");
		assertThat(preview.select("#preview a.original").attr("href")).isEqualTo(title.select("a.to-original").attr("href"));
	}

	@Test
	void groupsItemsByDayInSeoulTime() throws Exception {
		fixtures.item(source, "자정 직후", null, java.time.Instant.parse("2026-12-19T15:30:00Z"));
		fixtures.item(source, "자정 직전", null, java.time.Instant.parse("2026-12-19T14:30:00Z"));

		Document page = get("/");

		assertThat(page.select(".day h2 time").eachAttr("datetime")).containsExactly("2026-12-20", "2026-12-19");
		assertThat(page.select(".day h2").eachText()).containsExactly("12월 20일 (일)", "12월 19일 (토)");
	}

	@Test
	void categoryAndTagLinksFilterAndMarkCurrent() throws Exception {
		long infra = fixtures.category("infra");
		long infraSource = fixtures.source("인프라 블로그", infra);
		long backendItem = fixtures.item(source, "스프링 트랜잭션", null, NOW);
		fixtures.item(infraSource, "테라폼 모듈", null, NOW.minusSeconds(60));
		fixtures.tagItem(backendItem, fixtures.tag("spring"));

		Document home = get("/");
		String infraUrl = home.select(".facet a:containsOwn(infra)").attr("href");
		Document byCategory = get(infraUrl);
		Document byTag = get(home.select(".tag-list a:containsOwn(spring)").attr("href"));

		assertThat(titles(byCategory)).containsExactly("테라폼 모듈");
		assertThat(byCategory.select("a[aria-current=page]").eachText()).containsExactly("infra");
		assertThat(byCategory.select("h1").text()).isEqualTo("카테고리 infra");
		assertThat(titles(byTag)).containsExactly("스프링 트랜잭션");
		assertThat(byTag.select("a[aria-current=page]").eachText()).containsExactly("전체", "spring");
	}

	@Test
	void enhancementScriptIsDeferredAndAnnouncesThroughStatusRegion() throws Exception {
		long item = fixtures.item(source, "스프링 트랜잭션", null, NOW);
		fixtures.item(source, "카프카 컨슈머", null, NOW.minusSeconds(60));

		Document page = get("/?item=" + item);

		assertThat(page.select("script[src=/js/reader.js][defer]")).hasSize(1);
		assertThat(page.select("main #reader-status[role=status]")).hasSize(1);
		assertThat(page.select("a.to-preview[aria-current=true]").eachText()).containsExactly("스프링 트랜잭션");
		assertThat(status("/js/reader.js")).isEqualTo(200);
	}

	@Test
	void popularTagsAreTheTwentyMostUsedOrderedByItemCount() throws Exception {
		java.util.List<Long> items = IntStream.rangeClosed(1, 21)
			.mapToObj(n -> fixtures.item(source, "글 " + n, null, NOW.minusSeconds(n)))
			.toList();
		IntStream.rangeClosed(1, 21).forEach(count -> {
			long tag = fixtures.tag("t%02d".formatted(count));
			items.subList(0, count).forEach(item -> fixtures.tagItem(item, tag));
		});

		Document home = get("/");

		assertThat(home.select("nav .tag-list a").eachText())
			.containsExactlyElementsOf(IntStream.iterate(21, n -> n >= 2, n -> n - 1).mapToObj("t%02d"::formatted).toList());
	}

	@Test
	void malformedParametersAreBadRequest() throws Exception {
		assertThat(status("/?cursor=abc")).isEqualTo(400);
		assertThat(status("/?category=abc")).isEqualTo(400);
		assertThat(status("/?tag=abc")).isEqualTo(400);
		assertThat(status("/?item=abc")).isEqualTo(400);
	}

	@ParameterizedTest
	@ValueSource(strings = { "category", "tag" })
	void unknownFilterIdIsIgnored(String filter) throws Exception {
		fixtures.item(source, "스프링 트랜잭션", null, NOW);
		String unknown = filter + "=" + Long.MAX_VALUE;

		Document page = get("/?" + unknown);

		assertThat(titles(page)).containsExactly("스프링 트랜잭션");
		assertThat(page.select("h1").text()).isEqualTo("최신 글");
		assertThat(page.select("input[type=hidden]")).isEmpty();
		assertThat(page.select("a[href]").eachAttr("href")).allSatisfy(href -> assertThat(href).doesNotContain(unknown));
	}

	@Test
	void searchShownAndKeptIsTheBoundedSearchThatRan() throws Exception {
		fixtures.item(source, "카프카 컨슈머", null, NOW);
		String overLong = "가".repeat(SearchTerms.MAX_INPUT_LENGTH) + " 카프카";

		Document page = get("/?q=" + encode(overLong));

		assertThat(page.select("input#q").val()).isEqualTo("가".repeat(SearchTerms.MAX_INPUT_LENGTH));
		assertThat(page.select("h1").text()).doesNotContain("카프카");
		assertThat(titles(page)).isEmpty();
	}

	@Test
	void changingAFilterKeepsSearchAndOtherFiltersButDropsCursorAndPreview() throws Exception {
		long infra = fixtures.category("infra");
		long infraSource = fixtures.source("인프라 블로그", infra);
		long item = fixtures.item(infraSource, "C++ & 카프카 운영", null, NOW);
		long tag = fixtures.tag("kafka");
		fixtures.tagItem(item, tag);
		IntStream.range(0, ItemFeed.PAGE_SIZE)
			.forEach(n -> fixtures.tagItem(fixtures.item(infraSource, "C++ & 카프카 " + n, null, NOW.minusSeconds(n + 1)), tag));
		String q = "C++ & 카프카";

		Document first = get("/?q=" + encode(q) + "&tag=" + tag);
		Document second = get(first.select(".more a").attr("href") + "&item=" + item);
		Document filtered = get(second.select(".facet a:containsOwn(infra)").attr("href"));

		assertThat(second.select("input#q").val()).isEqualTo(q);
		assertThat(filtered.select("input#q").val()).isEqualTo(q);
		assertThat(filtered.select("input[type=hidden][name=tag]").val()).isEqualTo(String.valueOf(tag));
		assertThat(filtered.select("input[type=hidden][name=category]").val()).isEqualTo(String.valueOf(infra));
		assertThat(filtered.select(".facet a:containsOwn(infra)").attr("href")).doesNotContain("cursor=").doesNotContain("item=");
		assertThat(filtered.select("#preview h3")).isEmpty();
		assertThat(titles(filtered)).hasSize(ItemFeed.PAGE_SIZE);
	}

	static java.util.List<String> titles(Document page) {
		return page.select(".item-title a.to-original").eachText();
	}

	static String encode(String value) {
		return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
	}

	Document get(String path) throws IOException, InterruptedException {
		HttpResponse<String> response = send(path);
		assertThat(response.statusCode()).isEqualTo(200);
		return Jsoup.parse(response.body());
	}

	int status(String path) throws IOException, InterruptedException {
		return send(path).statusCode();
	}

	HttpResponse<String> send(String path) throws IOException, InterruptedException {
		return HttpClient.newHttpClient()
			.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
					HttpResponse.BodyHandlers.ofString());
	}

}
