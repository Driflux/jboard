import unittest

from review import MARKER, NO_FINDINGS, gate, label_changes, overall_signal, pipeline_labels, render, score


def changed(filename, additions=1, deletions=0, patch=True, previous=None):
    file = {"filename": filename, "additions": additions, "deletions": deletions}
    if patch:
        file["patch"] = "@@ -1 +1 @@"
    if previous:
        file["previous_filename"] = previous
    return file


def review(intent="green", architecture="green", tests="green", findings=(), raise_grade="none"):
    return {
        "intent": {"signal": intent, "note": ""},
        "architecture": {"signal": architecture, "note": ""},
        "tests": {"signal": tests, "note": ""},
        "findings": [{"severity": severity} for severity in findings],
        "risk_raise": {"grade": raise_grade, "reason": ""},
    }


class ScoreTest(unittest.TestCase):
    def assertGrade(self, files, grade, value):
        result = score(files)
        self.assertEqual((result["grade"], result["score"]), (grade, value), result["reasons"])

    def test_docs_and_tests_only_are_low(self):
        self.assertGrade([changed("README.md"), changed("src/test/java/a/FooTest.java")], "low", 8)

    def test_application_code_is_medium(self):
        self.assertGrade([changed("src/main/java/io/github/driflux/jboard/item/ItemService.java")], "medium", 32)

    def test_templates_count_as_behavior(self):
        self.assertGrade([changed("src/main/resources/templates/index.html")], "medium", 32)

    def test_sensitive_paths_are_high(self):
        for path in (
            "src/main/java/io/github/driflux/jboard/config/SecurityConfig.java",
            "src/main/java/io/github/driflux/jboard/admin/SourceController.java",
            "src/main/java/io/github/driflux/jboard/collector/RssFetcher.java",
            "src/main/resources/db/migration/V1__init.sql",
            "src/main/resources/application.properties",
            "build.gradle.kts",
            "Dockerfile",
            "compose.yaml",
        ):
            with self.subTest(path=path):
                self.assertGrade([changed(path)], "high", 72)

    def test_pipeline_files_are_always_high(self):
        for path in (".github/review/review.py", ".github/workflows/ci.yml", "REVIEW.md"):
            with self.subTest(path=path):
                self.assertEqual(score([changed(path)])["grade"], "high")

    def test_rename_out_of_sensitive_path_stays_high(self):
        self.assertGrade([changed("src/main/java/a/Moved.java", previous="src/main/java/a/security/Old.java")], "high", 72)

    def test_size_points_add_up(self):
        files = [changed(f"src/main/java/a/F{i}.java", additions=20) for i in range(11)]
        self.assertGrade(files, "medium", 32 + 12 + 10)

    def test_unreadable_diff_pushes_behavior_change_over_medium(self):
        files = [changed(f"src/main/java/a/F{i}.java", additions=20) for i in range(10)]
        files.append(changed("src/main/java/a/Big.java", additions=5000, patch=False))
        self.assertGrade(files, "high", 32 + 12 + 10 + 24)

    def test_no_files_is_low_zero(self):
        self.assertGrade([], "low", 0)


class SignalTest(unittest.TestCase):
    low = {"grade": "low"}

    def test_risk_grade_alone(self):
        self.assertEqual(overall_signal({"grade": "high"}, None), "red")

    def test_assessments_raise_to_orange_only(self):
        self.assertEqual(overall_signal(self.low, review(tests="orange")), "orange")

    def test_blocking_finding_is_red(self):
        self.assertEqual(overall_signal(self.low, review(findings=["minor", "blocking"])), "red")

    def test_risk_raise_high_is_red(self):
        self.assertEqual(overall_signal(self.low, review(raise_grade="high")), "red")


class GateTest(unittest.TestCase):
    medium = {"grade": "medium"}

    def test_medium_without_red_is_mergeable(self):
        self.assertEqual(gate(self.medium, review(findings=["suggestion"])), "mergeable")

    def test_red_needs_review(self):
        self.assertEqual(gate(self.medium, review(findings=["blocking"])), "needs-review")

    def test_missing_review_fails_closed(self):
        self.assertEqual(gate(self.medium, None), "unreviewable")

    def test_reviewed_label_overrides(self):
        self.assertEqual(gate({"grade": "high"}, None, reviewed=True), "reviewed")


class LabelTest(unittest.TestCase):
    def test_labels_follow_grade_and_state(self):
        self.assertEqual(pipeline_labels({"grade": "high"}, "needs-review"), {"risk:high", "needs-review"})
        self.assertEqual(pipeline_labels({"grade": "low"}, "mergeable"), {"risk:low"})
        self.assertEqual(pipeline_labels({"grade": "high"}, "reviewed"), {"risk:high"})

    def test_changes_replace_stale_pipeline_labels_only(self):
        current = {"risk:high", "needs-review", "feature", "reviewed"}
        add, remove = label_changes(current, {"risk:medium"})
        self.assertEqual(add, {"risk:medium"})
        self.assertEqual(remove, {"risk:high", "needs-review"})


class RenderTest(unittest.TestCase):
    def test_comment_starts_with_marker_and_shows_score_and_reasons(self):
        risk = score([changed("compose.yaml")])
        body = render(risk, NO_FINDINGS, gate(risk, NO_FINDINGS), "abcdef1234")
        self.assertTrue(body.startswith(MARKER))
        self.assertIn("🔴 사람 리뷰 필요 · 위험 72/100 (HIGH)", body)
        self.assertIn("민감 경로 변경: compose.yaml", body)
        self.assertIn("head abcdef1", body)

    def test_pipes_in_reasons_do_not_break_table(self):
        risk = {"score": 32, "grade": "medium", "reasons": [(32, "a|b")]}
        self.assertIn("a\\|b", render(risk, NO_FINDINGS, "mergeable", "abc"))


if __name__ == "__main__":
    unittest.main()
