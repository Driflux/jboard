package io.github.driflux.jboard.admin;

import io.github.driflux.jboard.collector.FeedDiscovery;
import io.github.driflux.jboard.collector.FeedDiscovery.Result.Found;
import io.github.driflux.jboard.collector.FeedDiscovery.Result.NotFound;
import io.github.driflux.jboard.source.SourceHealth;
import io.github.driflux.jboard.source.SourceLifecycle;
import io.github.driflux.jboard.source.SourceRow;
import io.github.driflux.jboard.source.SourceRows;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/sources")
class SourceAdminController {

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
		.withZone(ZoneId.of("Asia/Seoul"));

	private final SourceAdmin admin;

	private final SourceRows rows;

	private final FeedDiscovery discovery;

	SourceAdminController(SourceAdmin admin, SourceRows rows, FeedDiscovery discovery) {
		this.admin = admin;
		this.rows = rows;
		this.discovery = discovery;
	}

	@GetMapping
	String list(Model model) {
		List<SourceRow> all = rows.all();
		List<SourceRow> current = all.stream().filter(row -> row.lifecycle() != SourceLifecycle.ARCHIVED).toList();
		model.addAttribute("current", current);
		model.addAttribute("archived", all.stream().filter(row -> row.lifecycle() == SourceLifecycle.ARCHIVED).toList());
		model.addAttribute("healthCounts", healthCounts(current));
		model.addAttribute("time", new TimeLabels());
		return "admin/sources";
	}

	@GetMapping("/new")
	String newForm(Model model) {
		return form(model, SourceForm.empty(), Map.of(), "/admin/sources", "출처 등록");
	}

	@PostMapping("/discover")
	String discover(@RequestParam String url, Model model) {
		model.addAttribute("discoveryUrl", url);
		return switch (discovery.discover(url)) {
			case Found found -> {
				model.addAttribute("candidates", found.feedUrls());
				model.addAttribute("discovered", "피드 " + found.feedUrls().size() + "개를 찾았습니다. 피드 주소를 확인하고 이름과 카테고리를 입력하세요.");
				yield form(model, new SourceForm("", url, found.feedUrls().getFirst(), ""), Map.of(), "/admin/sources", "출처 등록");
			}
			case NotFound notFound -> {
				model.addAttribute("discoveryError", notFound.reason());
				yield form(model, new SourceForm("", url, "", ""), Map.of(), "/admin/sources", "출처 등록");
			}
		};
	}

	@PostMapping
	String create(SourceForm form, Model model, RedirectAttributes redirect) {
		Map<String, String> errors = admin.register(form);
		if (!errors.isEmpty()) {
			return form(model, form, errors, "/admin/sources", "출처 등록");
		}
		redirect.addFlashAttribute("message", "‘" + form.name() + "’ 출처를 등록했습니다.");
		return "redirect:/admin/sources";
	}

	@GetMapping("/{id}/edit")
	String editForm(@PathVariable long id, Model model) {
		return form(model, admin.form(id), Map.of(), "/admin/sources/" + id, "출처 수정");
	}

	@PostMapping("/{id}")
	String update(@PathVariable long id, SourceForm form, Model model, RedirectAttributes redirect) {
		Map<String, String> errors = admin.update(id, form);
		if (!errors.isEmpty()) {
			return form(model, form, errors, "/admin/sources/" + id, "출처 수정");
		}
		redirect.addFlashAttribute("message", "‘" + form.name() + "’ 출처를 수정했습니다.");
		return "redirect:/admin/sources";
	}

	@PostMapping("/{id}/accept-move")
	String acceptMove(@PathVariable long id, @RequestParam String feedUrl, RedirectAttributes redirect) {
		Map<String, String> errors = admin.acceptMove(id, feedUrl);
		redirect.addFlashAttribute("message", errors.isEmpty() ? "피드 주소를 새 주소로 바꿨습니다."
				: "새 주소로 바꾸지 못했습니다: " + String.join(" ", errors.values()));
		return "redirect:/admin/sources";
	}

	@PostMapping("/{id}/pause")
	String pause(@PathVariable long id, RedirectAttributes redirect) {
		admin.pause(id);
		redirect.addFlashAttribute("message", "출처를 일시정지했습니다.");
		return "redirect:/admin/sources";
	}

	@PostMapping("/{id}/resume")
	String resume(@PathVariable long id, RedirectAttributes redirect) {
		admin.resume(id);
		redirect.addFlashAttribute("message", "출처 수집을 재개했습니다.");
		return "redirect:/admin/sources";
	}

	@PostMapping("/{id}/archive")
	String archive(@PathVariable long id, RedirectAttributes redirect) {
		admin.archive(id);
		redirect.addFlashAttribute("message", "출처를 보관했습니다. 수집한 글은 그대로 남습니다.");
		return "redirect:/admin/sources";
	}

	@PostMapping("/{id}/collect")
	String collect(@PathVariable long id, RedirectAttributes redirect) {
		redirect.addFlashAttribute("message", switch (admin.collectNow(id)) {
			case SourceAdmin.CollectOutcome.Collected collected -> "수집했습니다. 새 글 " + collected.newItems() + "개.";
			case SourceAdmin.CollectOutcome.Failed failed -> "수집하지 못했습니다: " + failed.error();
			case SourceAdmin.CollectOutcome.Waiting waiting -> "실패 뒤 재시도 대기 중이라 수집하지 않았습니다. "
					+ TIME.format(waiting.until()) + " 이후에 다시 수집합니다.";
			case SourceAdmin.CollectOutcome.InProgress inProgress -> "이미 이 출처를 수집하고 있습니다. 잠시 뒤 목록을 새로 고쳐 주세요.";
			case SourceAdmin.CollectOutcome.Discarded discarded -> "수집하는 동안 피드 주소가 바뀌어 결과를 반영하지 않았습니다.";
		});
		return "redirect:/admin/sources";
	}

	@ExceptionHandler(IllegalStateException.class)
	@ResponseStatus(HttpStatus.CONFLICT)
	String conflict(Model model) {
		model.addAttribute("message", "지금 상태에서는 할 수 없는 작업입니다. 목록을 새로 고쳐 주세요.");
		return "admin/conflict";
	}

	private static Map<SourceHealth, Long> healthCounts(List<SourceRow> rows) {
		Map<SourceHealth, Long> counts = new EnumMap<>(SourceHealth.class);
		Arrays.stream(SourceHealth.values())
			.filter(health -> health != SourceHealth.ARCHIVED)
			.forEach(health -> counts.put(health, 0L));
		counts.putAll(rows.stream().collect(Collectors.groupingBy(SourceRow::health, Collectors.counting())));
		return counts;
	}

	private String form(Model model, SourceForm form, Map<String, String> errors, String action, String title) {
		model.addAttribute("form", form);
		model.addAttribute("errors", errors);
		model.addAttribute("action", action);
		model.addAttribute("title", title);
		model.addAttribute("categories", rows.categoryNames());
		return "admin/source-form";
	}

	static class TimeLabels {

		public String format(Instant instant) {
			return instant == null ? "없음" : TIME.format(instant);
		}

	}

}
