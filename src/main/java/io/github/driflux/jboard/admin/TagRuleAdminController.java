package io.github.driflux.jboard.admin;

import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/tag-rules")
class TagRuleAdminController {

	private final TagRuleAdmin admin;

	TagRuleAdminController(TagRuleAdmin admin) {
		this.admin = admin;
	}

	@GetMapping
	String list(Model model) {
		return page(model, TagRuleForm.empty(), Map.of());
	}

	@PostMapping
	String add(TagRuleForm form, Model model, RedirectAttributes redirect) {
		Map<String, String> errors = admin.add(form);
		if (!errors.isEmpty()) {
			return page(model, form, errors);
		}
		redirect.addFlashAttribute("message", "‘" + form.keyword() + "’ → ‘" + form.tag() + "’ 규칙을 추가했습니다. 다음 수집부터 적용됩니다.");
		return "redirect:/admin/tag-rules";
	}

	@PostMapping("/{id}/delete")
	String delete(@PathVariable long id, RedirectAttributes redirect) {
		admin.delete(id);
		redirect.addFlashAttribute("message", "규칙을 지웠습니다. 이미 붙은 태그는 그대로 남습니다.");
		return "redirect:/admin/tag-rules";
	}

	private String page(Model model, TagRuleForm form, Map<String, String> errors) {
		model.addAttribute("rules", admin.rules());
		model.addAttribute("tags", admin.tagNames());
		model.addAttribute("form", form);
		model.addAttribute("errors", errors);
		return "admin/tag-rules";
	}

}
