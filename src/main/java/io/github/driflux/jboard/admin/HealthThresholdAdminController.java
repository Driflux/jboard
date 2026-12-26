package io.github.driflux.jboard.admin;

import io.github.driflux.jboard.source.HealthSettings;
import io.github.driflux.jboard.source.HealthSettings.SourceOverrides;
import io.github.driflux.jboard.source.HealthThresholds;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class HealthThresholdAdminController {

	private static final String DEFAULTS_PATH = "/admin/health-thresholds";

	private final HealthSettings settings;

	HealthThresholdAdminController(HealthSettings settings) {
		this.settings = settings;
	}

	@GetMapping(DEFAULTS_PATH)
	String defaults(Model model) {
		return page(model, ThresholdForm.of(settings.defaults()), Map.of(), DEFAULTS_PATH, "상태 기준값", null);
	}

	@PostMapping(DEFAULTS_PATH)
	String saveDefaults(ThresholdForm form, Model model, RedirectAttributes redirect) {
		Map<String, String> errors = form.errors(false);
		if (!errors.isEmpty()) {
			return page(model, form, errors, DEFAULTS_PATH, "상태 기준값", null);
		}
		settings.updateDefaults(form.thresholds());
		redirect.addFlashAttribute("message", "전체 기본값을 저장했습니다.");
		return "redirect:" + DEFAULTS_PATH;
	}

	@GetMapping("/admin/sources/{id}/health-thresholds")
	String overrides(@PathVariable long id, Model model) {
		SourceOverrides current = existing(id);
		return page(model, ThresholdForm.of(current.values()), Map.of(), overridesPath(id), overridesTitle(current),
				settings.defaults());
	}

	@PostMapping("/admin/sources/{id}/health-thresholds")
	String saveOverrides(@PathVariable long id, ThresholdForm form, Model model, RedirectAttributes redirect) {
		SourceOverrides current = existing(id);
		Map<String, String> errors = form.errors(true);
		if (!errors.isEmpty()) {
			return page(model, form, errors, overridesPath(id), overridesTitle(current), settings.defaults());
		}
		if (!settings.updateOverrides(id, form.overrides())) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
		redirect.addFlashAttribute("message", "‘" + current.sourceName() + "’ 출처의 상태 기준값을 저장했습니다.");
		return "redirect:/admin/sources";
	}

	private SourceOverrides existing(long id) {
		return settings.overrides(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
	}

	private static String overridesPath(long id) {
		return "/admin/sources/" + id + "/health-thresholds";
	}

	private static String overridesTitle(SourceOverrides current) {
		return "‘" + current.sourceName() + "’ 상태 기준값";
	}

	private String page(Model model, ThresholdForm form, Map<String, String> errors, String action, String title,
			HealthThresholds defaults) {
		model.addAttribute("form", form);
		model.addAttribute("errors", errors);
		model.addAttribute("action", action);
		model.addAttribute("title", title);
		model.addAttribute("defaults", defaults);
		return "admin/health-thresholds";
	}

}
