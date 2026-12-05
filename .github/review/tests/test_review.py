import base64
import http.client
import json
import socket
import unittest

import review as review_module
from review import (
    INLINE_MARKER,
    MARKER,
    SCHEMA,
    build_input,
    commentable_lines,
    conforms,
    gate,
    inline_review,
    label_changes,
    overall_signal,
    pipeline_labels,
    place_findings,
    render,
    run_review,
    score,
)


def changed(filename, additions=1, deletions=0, patch=True, previous=None):
    file = {"filename": filename, "additions": additions, "deletions": deletions}
    if patch:
        file["patch"] = "\n".join([f"@@ -1,{deletions} +1,{additions} @@"] + ["-old"] * deletions + ["+new"] * additions)
    if previous:
        file["previous_filename"] = previous
    return file


def finding(severity="suggestion", path="src/main/java/a/A.java", line=2, rule=None, body="고칠 점"):
    return {"path": path, "line": line, "severity": severity, "rule": rule, "body": body}


def review(intent="green", architecture="green", tests="green", findings=(), raise_grade="none"):
    return {
        "summary": "요약",
        "intent": {"signal": intent, "note": "의도 메모"},
        "architecture": {"signal": architecture, "note": ""},
        "tests": {"signal": tests, "note": ""},
        "findings": [finding(severity) for severity in findings],
        "risk_raise": {"grade": raise_grade, "reason": "상향 이유" if raise_grade != "none" else ""},
        "human_review": {
            "why": "보안 경로 변경",
            "focus": [{"path": "src/main/java/a/A.java", "line": 2, "reason": "입력 검증"}],
            "checklist": [{"rule": "R-01", "item": "사설 IP 차단"}],
            "manual_checks": ["./gradlew build"],
            "impact": "수집기",
            "rollback": "revert",
        },
    }


def outcome(value=None, reason=None, usage=None):
    return {"review": value, "reason": reason, "model": "codex-test", "usage": usage}


def completed(value, usage=None):
    return {
        "status": "completed",
        "output": [
            {"type": "reasoning", "summary": []},
            {"type": "message", "content": [{"type": "output_text", "text": json.dumps(value)}]},
        ],
        "usage": usage or {"input_tokens": 1200, "input_tokens_details": {"cached_tokens": 1000}, "output_tokens": 300},
    }


PATCH = "\n".join([
    "@@ -1,3 +1,4 @@",
    " package a;",
    "+import b;",
    " class A {",
    "-  int x;",
    "+  long x;",
    "@@ -20,2 +21,3 @@ class A {",
    "   void f() {}",
    "+  void g() {}",
    " }",
    "\\ No newline at end of file",
])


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


class SchemaTest(unittest.TestCase):
    def test_valid_review_conforms(self):
        self.assertTrue(conforms(review(findings=["blocking"]), SCHEMA))

    def test_rule_may_be_string_or_null(self):
        value = review()
        value["findings"] = [finding(rule="R-02"), finding(rule=None)]
        self.assertTrue(conforms(value, SCHEMA))

    def test_rejects_red_assessment(self):
        self.assertFalse(conforms(review(tests="red"), SCHEMA))

    def test_rejects_unknown_severity_missing_and_extra_fields(self):
        unknown = review()
        unknown["findings"] = [finding(severity="critical")]
        missing = review()
        del missing["human_review"]["rollback"]
        extra = review()
        extra["score"] = 10
        for value in (unknown, missing, extra):
            with self.subTest(value=value):
                self.assertFalse(conforms(value, SCHEMA))

    def test_rejects_wrong_types(self):
        text_line = review()
        text_line["findings"] = [finding(line="2")]
        bool_line = review()
        bool_line["findings"] = [finding(line=True)]
        for value in (text_line, bool_line, [], None):
            with self.subTest(value=value):
                self.assertFalse(conforms(value, SCHEMA))

    def test_schema_is_strict(self):
        def objects(schema):
            if schema.get("type") == "object":
                yield schema
                for child in schema["properties"].values():
                    yield from objects(child)
            if schema.get("type") == "array":
                yield from objects(schema["items"])

        for schema in objects(SCHEMA):
            self.assertFalse(schema["additionalProperties"])
            self.assertEqual(set(schema["required"]), set(schema["properties"]))


class InputTest(unittest.TestCase):
    risk = {"score": 32, "grade": "medium", "reasons": [(32, "동작 코드·설정 변경: a.py")]}
    pr = {"title": "제목", "body": "본문"}

    def test_sections_follow_cache_friendly_order(self):
        messages, truncated = build_input("PROMPT", "RULES", self.risk, self.pr, [changed("a.py")])
        self.assertEqual(messages[0], {"role": "developer", "content": "PROMPT"})
        content = messages[1]["content"]
        positions = [content.index(text) for text in ("RULES", "32/100 (MEDIUM)", "제목: 제목", "본문", "### a.py")]
        self.assertEqual(positions, sorted(positions))
        self.assertEqual(truncated, [])
        self.assertNotIn("잘린 파일", content)

    def test_files_over_limit_are_listed_last(self):
        files = [
            {"filename": "small.py", "patch": "+a"},
            {"filename": "huge.py", "patch": "+" + "x" * 5000},
            {"filename": "tail.py", "patch": "+b"},
        ]
        messages, truncated = build_input("P", "R", self.risk, self.pr, files, limit=1000)
        content = messages[1]["content"]
        self.assertEqual(truncated, ["huge.py"])
        self.assertIn("### small.py", content)
        self.assertIn("### tail.py", content)
        self.assertNotIn("xxxx", content)
        self.assertTrue(content.endswith("## 한도 초과로 잘린 파일\n\n- huge.py"))

    def test_fixed_parts_over_limit_are_unreviewable(self):
        pr = {**self.pr, "changed_files": 0}
        result = run_review("P" * 200_000, "R", self.risk, pr, [], {"PR_REVIEW_OPENAI_API_KEY": "k"}, send=self.fail)
        self.assertIsNone(result["review"])
        self.assertIn("입력 한도 초과", result["reason"])

    def test_input_that_exactly_fits_is_not_truncated(self):
        files = [changed("a.py"), changed("b.py")]
        messages, _ = build_input("P", "R", self.risk, self.pr, files)
        exact = sum(len(m["content"].encode()) for m in messages)
        self.assertEqual(build_input("P", "R", self.risk, self.pr, files, limit=exact), (messages, []))

    def test_whole_input_stays_within_limit(self):
        files = [{"filename": f"f{i}.py", "patch": "+" + "x" * 50} for i in range(40)]
        for limit in (600, 900, 1500, 3000):
            with self.subTest(limit=limit):
                messages, _ = build_input("P", "R", self.risk, self.pr, files, limit=limit)
                self.assertLessEqual(sum(len(m["content"].encode()) for m in messages), limit)

    def fail(self, *args):
        raise AssertionError("호출하면 안 됨")


class RunReviewTest(unittest.TestCase):
    risk = {"score": 32, "grade": "medium", "reasons": []}
    pr = {"title": "t", "body": None}
    env = {"PR_REVIEW_OPENAI_API_KEY": "secret"}

    def run_with(self, response=None, error=None, env=None, files=None, changed_files=None):
        calls = []

        def send(url, headers, body, timeout):
            calls.append((url, headers, body, timeout))
            if error:
                raise error
            return response

        files = files or [changed("a.py")]
        pr = {**self.pr, "changed_files": len(files) if changed_files is None else changed_files}
        result = run_review("P", "R", self.risk, pr, files, self.env if env is None else env, send=send)
        return result, calls

    def test_valid_response_is_returned_with_usage(self):
        result, calls = self.run_with(completed(review(findings=["minor"])))
        self.assertEqual(result["review"]["findings"][0]["severity"], "minor")
        self.assertEqual(result["usage"], {"input": 1200, "cached": 1000, "output": 300})
        self.assertIsNone(result["reason"])
        url, headers, body, _ = calls[0]
        self.assertEqual(url, "https://api.openai.com/v1/responses")
        self.assertEqual(headers["Authorization"], "Bearer secret")
        self.assertEqual(body["model"], "codex-6.2-sol")
        self.assertEqual(body["reasoning"], {"effort": "medium"})
        self.assertTrue(body["text"]["format"]["strict"])
        self.assertIs(body["text"]["format"]["schema"], SCHEMA)

    def test_model_and_effort_come_from_env(self):
        env = {**self.env, "PR_REVIEW_MODEL": "other", "PR_REVIEW_EFFORT": "high"}
        result, calls = self.run_with(completed(review()), env=env)
        self.assertEqual(result["model"], "other")
        self.assertEqual((calls[0][2]["model"], calls[0][2]["reasoning"]["effort"]), ("other", "high"))

    def test_empty_env_values_fall_back_to_defaults(self):
        result, calls = self.run_with(completed(review()), env={**self.env, "PR_REVIEW_MODEL": "", "PR_REVIEW_EFFORT": ""})
        self.assertEqual(calls[0][2]["reasoning"]["effort"], "medium")
        self.assertEqual(result["model"], "codex-6.2-sol")

    def test_failures_are_unreviewable(self):
        cases = {
            "키 없음": dict(env={}),
            "네트워크 오류": dict(error=OSError("connection reset")),
            "본문 수신 중단": dict(error=http.client.IncompleteRead(b"")),
            "루트가 배열": dict(response=[]),
            "output이 null": dict(response={"status": "completed", "output": None}),
            "usage가 문자열": dict(response={**completed(review()), "usage": "x"}),
            "시간 초과": dict(error=socket.timeout("timed out")),
            "JSON 아닌 HTTP 본문": dict(error=ValueError("bad json")),
            "미완료": dict(response={"status": "incomplete", "output": []}),
            "텍스트 없음": dict(response={"status": "completed", "output": []}),
            "JSON 아님": dict(response={"status": "completed", "output": [{"type": "message", "content": [{"type": "output_text", "text": "{"}]}]}),
            "스키마 불일치": dict(response=completed({"summary": "x"})),
        }
        for name, case in cases.items():
            with self.subTest(name):
                result, _ = self.run_with(**case)
                self.assertIsNone(result["review"])
                self.assertTrue(result["reason"])
                self.assertEqual(gate(self.risk, result["review"]), "unreviewable")

    def test_missing_patch_is_unreviewable_without_call(self):
        result, calls = self.run_with(completed(review()), files=[changed("big.java", additions=5000, patch=False)])
        self.assertEqual(calls, [])
        self.assertIn("diff 확인 불가: big.java", result["reason"])

    def test_unseen_changes_are_unreviewable_without_call(self):
        cases = {
            "빈 patch": dict(files=[{"filename": "a.py", "additions": 1, "deletions": 0, "changes": 1, "patch": ""}]),
            "바이너리": dict(files=[{"filename": "logo.png", "status": "modified", "additions": 0, "deletions": 0, "changes": 0}]),
            "파일 목록 상한": dict(files=[changed("a.py")], changed_files=3001),
            "patch 줄 수 불일치": dict(files=[{"filename": "a.py", "additions": 2, "deletions": 0, "patch": "@@ -1 +1,2 @@\n a\n+b"}]),
            "hunk 범위 미달": dict(files=[{"filename": "a.py", "additions": 1, "deletions": 0, "patch": "@@ -1,2 +1,3 @@\n a\n+b"}]),
        }
        for name, case in cases.items():
            with self.subTest(name):
                result, calls = self.run_with(completed(review()), **case)
                self.assertEqual(calls, [])
                self.assertIsNone(result["review"])

    def test_pure_rename_needs_no_diff(self):
        files = [{"filename": "b.py", "previous_filename": "a.py", "status": "renamed", "additions": 0, "deletions": 0, "changes": 0}]
        result, calls = self.run_with(completed(review()), files=files)
        self.assertEqual(len(calls), 1)
        self.assertIsNotNone(result["review"])

    def test_truncated_files_raise_risk_to_high(self):
        files = [{"filename": "huge.py", "additions": 1, "deletions": 0, "patch": "@@ -0,0 +1 @@\n+" + "x" * 200_000}]
        result, _ = self.run_with(completed(review()), files=files)
        self.assertEqual(result["review"]["risk_raise"]["grade"], "high")
        self.assertIn("huge.py", result["review"]["risk_raise"]["reason"])
        self.assertEqual(gate(self.risk, result["review"]), "needs-review")


class LineMappingTest(unittest.TestCase):
    def test_added_and_context_lines_on_new_side(self):
        self.assertEqual(commentable_lines(PATCH), {1, 2, 3, 4, 21, 22, 23})

    def test_only_newlines_split_lines(self):
        self.assertEqual(commentable_lines("@@ -1,2 +1,2 @@\n a\u2028b\n+c"), {1, 2})

    def test_empty_patch_has_no_lines(self):
        self.assertEqual(commentable_lines(""), set())

    def test_findings_outside_diff_are_unlocated(self):
        files = [{"filename": "src/main/java/a/A.java", "patch": PATCH}]
        located = finding(line=22)
        far = finding(severity="blocking", line=10)
        other = finding(path="b.java", line=1)
        inline, unlocated = place_findings([located, far, other], files)
        self.assertEqual(inline, [located])
        self.assertEqual(unlocated, [far, other])

    def test_inline_review_is_single_comment_review(self):
        body = inline_review("abc123", [finding(severity="blocking", line=22, rule="R-01", body="차단 필요")])
        self.assertEqual(body["event"], "COMMENT")
        self.assertEqual(body["commit_id"], "abc123")
        self.assertTrue(body["body"].startswith(INLINE_MARKER))
        self.assertEqual(body["comments"], [{
            "path": "src/main/java/a/A.java",
            "line": 22,
            "side": "RIGHT",
            "body": "🔴 **blocking** [R-01] 차단 필요",
        }])


class RenderTest(unittest.TestCase):
    medium = {"score": 32, "grade": "medium", "reasons": [(32, "동작 코드·설정 변경: a.py")]}

    def test_comment_starts_with_marker_and_shows_score_and_reasons(self):
        risk = score([changed("compose.yaml")])
        body = render(risk, outcome(reason="키 없음"), "unreviewable", "abcdef1234")
        self.assertTrue(body.startswith(MARKER))
        self.assertIn("🔴 리뷰 불가 · 위험 72/100 (HIGH)", body)
        self.assertIn("민감 경로 변경: compose.yaml", body)
        self.assertIn("리뷰 불가: 키 없음", body)
        self.assertIn("head abcdef1 · 모델 codex-test", body)
        self.assertNotIn("사람 리뷰 요약", body)

    def test_pipes_in_reasons_do_not_break_table(self):
        risk = {"score": 32, "grade": "medium", "reasons": [(32, "a|b")]}
        self.assertIn("a\\|b", render(risk, outcome(review()), "mergeable", "abc"))

    def test_review_rows_and_tokens(self):
        value = review(tests="orange", findings=["suggestion", "minor", "minor"])
        usage = {"input": 1200, "cached": 1000, "output": 300}
        body = render(self.medium, outcome(value, usage=usage), "mergeable", "abcdef1234")
        self.assertIn("## 🟠 자동 머지 가능", body)
        self.assertIn("| 의도 | 🟢 | 의도 메모 |", body)
        self.assertIn("| 테스트 | 🟠 |", body)
        self.assertIn("| 지적 수 | 🟠 | blocking 0 · suggestion 1 · minor 2 |", body)
        self.assertIn("입력 1200 (캐시 1000) · 출력 300 토큰", body)
        self.assertNotIn("사람 리뷰 요약", body)
        self.assertNotIn("위험 상향", body)

    def test_red_shows_human_review_summary(self):
        value = review(raise_grade="high")
        body = render(self.medium, outcome(value), gate(self.medium, value), "abc")
        self.assertIn("## 🔴 사람 리뷰 필요", body)
        self.assertIn("| 위험 상향 | 🔴 | HIGH: 상향 이유 |", body)
        for text in (
            "**사람이 봐야 하는 이유**: 보안 경로 변경",
            "- `src/main/java/a/A.java:2` 입력 검증",
            "- [ ] [R-01] 사설 IP 차단",
            "- ./gradlew build",
            "**영향 범위**: 수집기",
            "**되돌리기**: revert",
        ):
            self.assertIn(text, body)

    def test_high_risk_shows_human_review_summary(self):
        risk = score([changed("compose.yaml")])
        self.assertIn("사람 리뷰 요약", render(risk, outcome(review()), "needs-review", "abc"))

    def test_reposted_findings_are_listed_when_inline_review_exists(self):
        value = review(findings=["blocking"])
        body = render(self.medium, outcome(value), "needs-review", "abc", (), value["findings"])
        self.assertIn("같은 head의 인라인 리뷰가 이미 있어 다시 달지 않음", body)
        self.assertIn("- `src/main/java/a/A.java:2` 🔴 **blocking** 고칠 점", body)

    def test_unlocated_findings_keep_red_icon(self):
        value = review()
        far = finding(severity="blocking", line=99, rule="R-02", body="utext 사용")
        value["findings"] = [far]
        body = render(self.medium, outcome(value), gate(self.medium, value), "abc", [far])
        self.assertIn("### 위치 확인 불가 지적", body)
        self.assertIn("- `src/main/java/a/A.java:99` 🔴 **blocking** [R-02] utext 사용", body)


class FakeGitHub:
    def __init__(self, files, later_body="본문", later_base="b1", reviews=(), fail_reviews=False):
        self.files = files
        self.later_body = later_body
        self.later_base = later_base
        self.reviews = list(reviews)
        self.fail_reviews = fail_reviews
        self.pr_reads = 0
        self.calls = []

    def pr(self, body, base):
        return {
            "head": {"sha": "abc"},
            "base": {"ref": "dev", "sha": base, "repo": {"default_branch": "dev"}},
            "title": "제목",
            "body": body,
            "labels": [],
            "changed_files": len(self.files),
        }

    def request(self, method, path, body=None):
        self.calls.append((method, path, body))
        if path == "/pulls/7":
            self.pr_reads += 1
            first = self.pr_reads == 1
            return self.pr("본문" if first else self.later_body, "b1" if first else self.later_base)
        if path.startswith("/contents/"):
            return {"content": base64.b64encode("규칙".encode()).decode()}
        if path.startswith("/issues/7/comments") and method == "POST":
            return {"html_url": "https://example.com/c"}
        return None

    def paginate(self, path):
        if path == "/pulls/7/files":
            return self.files
        if path == "/pulls/7/reviews":
            if self.fail_reviews:
                raise OSError("reviews 조회 실패")
            return self.reviews
        return []

    def statuses(self):
        return [body["state"] for method, path, body in self.calls if path == "/statuses/abc"]


class PublishTest(unittest.TestCase):
    files = [{"filename": "docs/a.md", "additions": 1, "deletions": 0, "patch": "@@ -0,0 +1 @@\n+a"}]

    def run_with(self, github, value):
        def fake_review(*args, **kwargs):
            return outcome(value)

        original = review_module.run_review
        review_module.run_review = fake_review
        try:
            review_module.review_pull_request(github, 7, "abc", True, {})
        finally:
            review_module.run_review = original

    def test_success_is_recorded_after_pending(self):
        github = FakeGitHub(self.files)
        self.run_with(github, review())
        self.assertEqual(github.statuses(), ["pending", "success"])

    def test_body_change_during_review_skips_publishing(self):
        github = FakeGitHub(self.files, later_body="바뀐 본문")
        self.run_with(github, review())
        self.assertEqual(github.statuses(), ["pending"])

    def test_base_advance_during_review_skips_publishing(self):
        github = FakeGitHub(self.files, later_base="b2")
        self.run_with(github, review())
        self.assertEqual(github.statuses(), ["pending"])

    def test_failure_is_recorded_before_review_lookup(self):
        value = review()
        value["findings"] = [finding(severity="blocking", path="docs/a.md", line=1)]
        github = FakeGitHub(self.files, fail_reviews=True)
        with self.assertRaises(OSError):
            self.run_with(github, value)
        self.assertEqual(github.statuses(), ["pending", "failure"])

    def test_inline_review_is_not_posted_twice_for_same_head(self):
        value = review()
        value["findings"] = [finding(severity="minor", path="docs/a.md", line=1)]
        existing = {"user": {"login": "github-actions[bot]"}, "commit_id": "abc", "body": INLINE_MARKER}
        github = FakeGitHub(self.files, reviews=[existing])
        self.run_with(github, value)
        self.assertFalse([c for c in github.calls if c[:2] == ("POST", "/pulls/7/reviews")])
        comment = next(body for method, path, body in github.calls if path == "/issues/7/comments" and method == "POST")
        self.assertIn("다시 달지 않음", comment["body"])


if __name__ == "__main__":
    unittest.main()
