package io.github.driflux.jboard.reader;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

@Controller
class ReaderController {

	static final ZoneId READER_ZONE = ZoneId.of("Asia/Seoul");

	private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN);

	private static final DateTimeFormatter TIME_LABEL = DateTimeFormatter.ofPattern("HH:mm");

	private final ItemFeed feed;

	private final ReaderFacets facets;

	ReaderController(ItemFeed feed, ReaderFacets facets) {
		this.feed = feed;
		this.facets = facets;
	}

	@GetMapping("/")
	String read(@RequestParam Optional<String> q, @RequestParam Optional<Long> category, @RequestParam Optional<Long> tag,
			@RequestParam Optional<String> cursor, @RequestParam Optional<Long> item, Model model) {
		Optional<String> query = q.map(value -> SearchTerms.bounded(value.strip()).strip()).filter(value -> !value.isEmpty());
		Optional<FeedCursor> after = cursor.map(token -> FeedCursor.parse(token)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid cursor")));
		Optional<Facet> categoryFilter = category.flatMap(id -> facets.categoryName(id).map(name -> new Facet(id, name)));
		Optional<Facet> tagFilter = tag.flatMap(id -> facets.tagName(id).map(name -> new Facet(id, name)));
		Optional<Long> knownCategory = categoryFilter.map(Facet::id);
		Optional<Long> knownTag = tagFilter.map(Facet::id);
		ReaderState state = new ReaderState(query, knownCategory, knownTag, cursor, item);
		Optional<SearchTerms> search = query.flatMap(SearchTerms::parse);
		boolean searchTooShort = query.isPresent() && search.isEmpty();
		FeedPage page = searchTooShort ? new FeedPage(List.of(), Optional.empty())
				: feed.page(new FeedQuery(search, knownCategory, knownTag, after));
		model.addAttribute("state", state);
		model.addAttribute("heading", heading(query, categoryFilter, tagFilter));
		model.addAttribute("searchTooShort", searchTooShort);
		model.addAttribute("days", days(page.items(), state));
		model.addAttribute("nextUrl", page.next().map(next -> state.withCursor(next.token())).orElse(null));
		model.addAttribute("preview", item.flatMap(feed::card).orElse(null));
		model.addAttribute("categories", facets.categories());
		model.addAttribute("tags", facets.popularTags());
		return "reader";
	}

	private static String heading(Optional<String> query, Optional<Facet> category, Optional<Facet> tag) {
		StringBuilder heading = new StringBuilder();
		query.ifPresent(value -> heading.append("‘").append(value).append("’ 검색 결과"));
		category.ifPresent(facet -> append(heading, "카테고리 " + facet.name()));
		tag.ifPresent(facet -> append(heading, "태그 " + facet.name()));
		return heading.isEmpty() ? "최신 글" : heading.toString();
	}

	private static void append(StringBuilder heading, String part) {
		heading.append(heading.isEmpty() ? "" : " · ").append(part);
	}

	private static List<Day> days(List<ItemCard> items, ReaderState state) {
		Map<LocalDate, List<Entry>> byDate = new LinkedHashMap<>();
		for (ItemCard card : items) {
			ZonedDateTime listed = card.listedAt().atZone(READER_ZONE);
			byDate.computeIfAbsent(listed.toLocalDate(), date -> new ArrayList<>())
				.add(new Entry(card, listed.toOffsetDateTime().toString(), TIME_LABEL.format(listed), state.withItem(card.id())));
		}
		return byDate.entrySet()
			.stream()
			.map(day -> new Day(day.getKey().toString(), DAY_LABEL.format(day.getKey()), day.getValue()))
			.toList();
	}

	record Day(String date, String label, List<Entry> entries) {
	}

	record Entry(ItemCard card, String datetime, String time, String previewUrl) {
	}

}
