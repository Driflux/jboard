import contextlib
import io
import unittest
import urllib.error

import review as review_module
from review import (
    MARKER,
    accept_reviewed,
    forbidden_files,
    gate,
    is_admin,
    label_changes,
    last_reviewed_labeling,
    pipeline_labels,
    relevant_event,
    render,
    score,
    should_enable_auto_merge,
    stored_verdict,
    unseen_changes,
    verdict_data,
    with_verdict,
)


def changed(filename, additions=1, deletions=0, patch=True, previous=None):
    file = {"filename": filename, "additions": additions, "deletions": deletions}
    if patch:
        file["patch"] = "\n".join([f"@@ -1,{deletions} +1,{additions} @@"] + ["-old"] * deletions + ["+new"] * additions)
    if previous:
        file["previous_filename"] = previous
    return file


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


class UnseenChangesTest(unittest.TestCase):
    def unseen(self, files, changed_files=None):
        return unseen_changes({"changed_files": len(files) if changed_files is None else changed_files}, files)

    def test_complete_diff_is_seen(self):
        self.assertIsNone(self.unseen([changed("a.py", additions=2, deletions=1)]))

    def test_missing_patch_is_unseen(self):
        self.assertEqual(self.unseen([changed("big.java", additions=5000, patch=False)]), "diff 확인 불가: big.java")

    def test_unconfirmed_diffs_are_unseen(self):
        cases = {
            "빈 patch": dict(files=[{"filename": "a.py", "additions": 1, "deletions": 0, "changes": 1, "patch": ""}]),
            "바이너리": dict(files=[{"filename": "logo.png", "status": "modified", "additions": 0, "deletions": 0, "changes": 0}]),
            "파일 목록 상한": dict(files=[changed("a.py")], changed_files=3001),
            "patch 줄 수 불일치": dict(files=[{"filename": "a.py", "additions": 2, "deletions": 0, "patch": "@@ -1 +1,2 @@\n a\n+b"}]),
            "hunk 없는 patch": dict(files=[{"filename": "a.py", "additions": 0, "deletions": 0, "patch": "malformed"}]),
            "hunk 범위 미달": dict(files=[{"filename": "a.py", "additions": 1, "deletions": 0, "patch": "@@ -1,2 +1,3 @@\n a\n+b"}]),
        }
        for name, case in cases.items():
            with self.subTest(name):
                self.assertTrue(self.unseen(**case))

    def test_pure_rename_needs_no_diff(self):
        files = [{"filename": "b.py", "previous_filename": "a.py", "status": "renamed", "additions": 0, "deletions": 0, "changes": 0}]
        self.assertIsNone(self.unseen(files))

    def test_no_newline_marker_does_not_count(self):
        patch = "@@ -1,2 +1,2 @@\n a\n-b\n\\ No newline at end of file\n+b\n\\ No newline at end of file"
        self.assertIsNone(self.unseen([{"filename": "a.py", "additions": 1, "deletions": 1, "patch": patch}]))


class GateTest(unittest.TestCase):
    def test_only_low_is_mergeable(self):
        self.assertEqual(gate({"grade": "low"}), "mergeable")
        self.assertEqual(gate({"grade": "medium"}), "needs-review")
        self.assertEqual(gate({"grade": "high"}), "needs-review")

    def test_unseen_changes_fail_closed(self):
        self.assertEqual(gate({"grade": "low"}, "diff 확인 불가: logo.png"), "unreviewable")

    def test_reviewed_label_overrides(self):
        self.assertEqual(gate({"grade": "high"}, "diff 확인 불가: logo.png", reviewed=True), "reviewed")

    def test_forbidden_files_block_even_when_reviewed(self):
        self.assertEqual(gate({"grade": "low"}, reviewed=True, forbidden=[".env"]), "forbidden")

    def test_incomplete_file_list_is_not_overridden_by_reviewed(self):
        self.assertEqual(gate({"grade": "low"}, "변경 파일 목록 불완전: 1/2개", reviewed=True, listed=False), "unreviewable")


class ForbiddenFilesTest(unittest.TestCase):
    def test_secret_like_files_are_forbidden(self):
        names = [".env", "deploy/.env.prod", ".env.prod.pub", ".envrc", "certs/server.PEM", "tls.key", "keystore.p12", "app.jks", "id_rsa", "id_ed25519"]
        self.assertEqual(forbidden_files([changed(name) for name in names]), names)

    def test_example_env_public_keys_and_ordinary_files_are_allowed(self):
        names = [".env.example", "id_ed25519.pub", "src/main/java/Key.java", "docs/env.md", "monkey.txt"]
        self.assertEqual(forbidden_files([changed(name) for name in names]), [])

    def test_renaming_from_or_to_a_secret_name_is_forbidden(self):
        to_secret = dict(changed(".env", previous="notes.txt"), status="renamed")
        from_secret = dict(changed("notes.txt", previous=".env"), status="renamed")
        self.assertEqual(forbidden_files([to_secret]), [".env"])
        self.assertEqual(forbidden_files([from_secret]), [".env"])

    def test_removing_a_secret_file_is_allowed(self):
        removed = dict(changed(".env"), status="removed")
        self.assertEqual(forbidden_files([removed]), [])


class LabelTest(unittest.TestCase):
    def test_labels_follow_grade_and_state(self):
        self.assertEqual(pipeline_labels({"grade": "high"}, "needs-review"), {"risk:high", "needs-review"})
        self.assertEqual(pipeline_labels({"grade": "low"}, "mergeable"), {"risk:low"})
        self.assertEqual(pipeline_labels({"grade": "low"}, "unreviewable"), {"risk:low", "unreviewable"})
        self.assertEqual(pipeline_labels({"grade": "high"}, "reviewed"), {"risk:high"})

    def test_changes_replace_stale_pipeline_labels_only(self):
        current = {"risk:high", "needs-review", "feature", "reviewed"}
        add, remove = label_changes(current, {"risk:medium"})
        self.assertEqual(add, {"risk:medium"})
        self.assertEqual(remove, {"risk:high", "needs-review"})


class RenderTest(unittest.TestCase):
    def test_comment_starts_with_marker_and_shows_score_and_reasons(self):
        risk = score([changed("compose.yaml")])
        body = render(risk, None, gate(risk), "abcdef1234")
        self.assertTrue(body.startswith(MARKER))
        self.assertIn("🔴 사람 리뷰 필요 · 위험 72/100 (HIGH)", body)
        self.assertIn("민감 경로 변경: compose.yaml", body)
        self.assertIn("PR 본문 참조", body)
        self.assertIn("head abcdef1", body)

    def test_low_risk_is_green_mergeable(self):
        risk = score([changed("README.md")])
        self.assertIn("🟢 자동 머지 가능 · 위험 8/100 (LOW)", render(risk, None, gate(risk), "abc"))

    def test_unseen_reason_is_shown(self):
        risk = score([changed("README.md")])
        body = render(risk, "diff 확인 불가: logo.png", "unreviewable", "abc")
        self.assertIn("🔴 diff 확인 불가 · 위험 8/100 (LOW)", body)
        self.assertIn("\ndiff 확인 불가: logo.png\n", body)

    def test_forbidden_reason_is_shown(self):
        risk = score([changed(".env")])
        body = render(risk, None, "forbidden", "abc", [".env"])
        self.assertIn("🔴 비밀값 파일 포함", body)
        self.assertIn("reviewed` 라벨로도 통과하지 않습니다: .env", body)

    def test_pipes_in_reasons_do_not_break_table(self):
        risk = {"score": 32, "grade": "medium", "reasons": [(32, "a|b")]}
        self.assertIn("a\\|b", render(risk, None, "needs-review", "abc"))


class EventFilterTest(unittest.TestCase):
    def test_only_reviewed_label_changes_are_relevant(self):
        self.assertTrue(relevant_event("labeled", "reviewed"))
        self.assertTrue(relevant_event("unlabeled", "reviewed"))
        self.assertFalse(relevant_event("labeled", "feature"))
        self.assertFalse(relevant_event("unlabeled", "risk:high"))

    def test_other_actions_are_relevant(self):
        for action in ("opened", "synchronize", "edited", "reopened", "ready_for_review", ""):
            with self.subTest(action=action):
                self.assertTrue(relevant_event(action, ""))


class ReviewedLabelTest(unittest.TestCase):
    verdict = {"input": ["abc", "dev"], "state": "needs-review", "approval": None}
    approved = {**verdict, "state": "reviewed", "approval": 11}
    approval = {"id": 11, "created_at": "2026-12-06T10:00:00Z"}
    pr = {"head": {"sha": "abc"}, "base": {"ref": "dev", "sha": "b1"}, "title": "다른 제목", "body": "다른 본문"}
    before = "2026-12-06T09:59:00Z"
    after = "2026-12-06T10:01:00Z"

    def test_last_reviewed_labeling_wins(self):
        events = [
            {"event": "labeled", "label": {"name": "reviewed"}, "actor": {"login": "admin"}},
            {"event": "unlabeled", "label": {"name": "reviewed"}, "actor": {"login": "admin"}},
            {"event": "labeled", "label": {"name": "feature"}, "actor": {"login": "other"}},
            {"event": "labeled", "label": {"name": "Reviewed"}, "actor": {"login": "writer"}},
            {"event": "committed"},
        ]
        self.assertEqual(last_reviewed_labeling(events)["actor"]["login"], "writer")
        self.assertIsNone(last_reviewed_labeling(events[1:3]))

    def test_same_second_or_missing_times_are_rejected(self):
        self.assertFalse(accept_reviewed("labeled", self.approval, self.verdict, self.approval["created_at"], self.pr))
        self.assertFalse(accept_reviewed("labeled", self.approval, self.verdict, None, self.pr))
        self.assertFalse(accept_reviewed("labeled", {"id": 11}, self.verdict, self.before, self.pr))

    def test_approval_is_tied_to_labeling_event(self):
        self.assertFalse(accept_reviewed("edited", {**self.approval, "id": 12}, self.approved, self.after, self.pr))
        self.assertFalse(accept_reviewed("edited", {"id": None}, {**self.approved, "approval": None}, self.after, self.pr))

    def test_new_admin_labeling_can_reapprove_same_diff(self):
        self.assertTrue(accept_reviewed("labeled", {**self.approval, "id": 12}, self.approved, self.before, self.pr))

    def test_base_branch_change_drops_approval(self):
        moved = {**self.pr, "base": {"ref": "main", "sha": "m1"}}
        self.assertFalse(accept_reviewed("edited", self.approval, self.approved, self.before, moved))
        self.assertFalse(accept_reviewed("labeled", self.approval, self.verdict, self.before, moved))

    def test_base_branch_advance_keeps_approval(self):
        advanced = {**self.pr, "base": {"ref": "dev", "sha": "b2"}}
        self.assertTrue(accept_reviewed("edited", self.approval, self.approved, self.after, advanced))

    def test_admin_label_after_head_verdict_is_accepted(self):
        self.assertTrue(accept_reviewed("labeled", self.approval, self.verdict, self.before, self.pr))

    def test_label_before_head_verdict_is_rejected(self):
        self.assertFalse(accept_reviewed("labeled", self.approval, self.verdict, self.after, self.pr))
        self.assertFalse(accept_reviewed("labeled", self.approval, None, "", self.pr))

    def test_non_admin_label_is_rejected(self):
        self.assertFalse(accept_reviewed("labeled", None, self.verdict, self.before, self.pr))

    def test_new_push_drops_label(self):
        self.assertFalse(accept_reviewed("synchronize", self.approval, self.approved, self.before, self.pr))

    def test_approved_head_is_kept_on_other_events(self):
        for action in ("edited", "unlabeled", "labeled"):
            with self.subTest(action=action):
                self.assertTrue(accept_reviewed(action, self.approval, self.approved, self.after, self.pr))

    def test_label_after_verdict_is_accepted_when_labeled_run_was_cancelled(self):
        for action in ("edited", "reopened", "ready_for_review"):
            with self.subTest(action=action):
                self.assertTrue(accept_reviewed(action, self.approval, self.verdict, self.before, self.pr))
                self.assertFalse(accept_reviewed(action, self.approval, self.verdict, self.after, self.pr))

    def test_admin_permission(self):
        class Permissions:
            def request(self, method, path, body=None):
                if path == "/collaborators/ghost/permission":
                    raise urllib.error.HTTPError(path, 404, "Not Found", {}, None)
                return {"permission": {"/collaborators/boss/permission": "admin"}.get(path, "write")}

        self.assertTrue(is_admin(Permissions(), "boss"))
        self.assertFalse(is_admin(Permissions(), "writer"))
        self.assertFalse(is_admin(Permissions(), "ghost"))

    def test_label_filter_ignores_case(self):
        self.assertTrue(relevant_event("labeled", "Reviewed"))


class VerdictDataTest(unittest.TestCase):
    key = ["abc", "dev"]

    def test_round_trip_for_same_head(self):
        body = with_verdict(f"{MARKER}\n본문", verdict_data(self.key, "reviewed", 11))
        self.assertEqual(stored_verdict(body, "abc"), {"input": self.key, "state": "reviewed", "approval": 11})

    def test_comment_end_in_values_is_escaped(self):
        data = verdict_data(["abc", "feature/a-->b"], "mergeable", None)
        self.assertEqual(data.count("-->"), 1)
        self.assertEqual(stored_verdict(f"x\n{data}", "abc")["input"], ["abc", "feature/a-->b"])

    def test_only_trailing_marker_is_read(self):
        fake = verdict_data(self.key, "reviewed", 11)
        real = verdict_data(self.key, "needs-review", None)
        body = with_verdict(f"{MARKER}\n{fake}\n요약", real)
        self.assertEqual(stored_verdict(body, "abc")["state"], "needs-review")
        self.assertIsNone(stored_verdict(f"{MARKER}\n{fake}\n요약", "abc"))

    def test_other_head_or_broken_data_is_ignored(self):
        def body(key=None, state="mergeable", approval=None):
            return f"x\n{verdict_data(key or self.key, state, approval)}"

        cases = {
            "다른 head": (body(), "def"),
            "빈 본문": ("", "abc"),
            "본문 없음": (None, "abc"),
            "state 배열": (body(state=["reviewed"]), "abc"),
            "알 수 없는 state": (body(state="approved"), "abc"),
            "input 길이": (body(key=["abc"]), "abc"),
            "approval 문자열": (body(approval="11"), "abc"),
            "approval 불리언": (body(approval=True), "abc"),
            "예전 형식": ('x\n<!-- jboard-review-verdict {"input":["abc","dev","b1","t","b"],"state":"mergeable","approval":null,"outcome":{}} -->', "abc"),
            "예전 input": ('x\n<!-- jboard-review-verdict {"input":["abc","dev","b1","t","b"],"state":"mergeable","approval":null} -->', "abc"),
            "JSON 아님": ("x\n<!-- jboard-review-verdict {x -->", "abc"),
        }
        for name, (text, head) in cases.items():
            with self.subTest(name):
                self.assertIsNone(stored_verdict(text, head))

    def test_oversized_comment_skips_verdict(self):
        self.assertEqual(with_verdict("x" * 65_000, "y" * 1_000), "x" * 65_000)


class AutoMergeTest(unittest.TestCase):
    def test_enabled_only_for_passing_states(self):
        self.assertTrue(should_enable_auto_merge("mergeable", {"auto_merge": None}))
        self.assertTrue(should_enable_auto_merge("reviewed", {}))
        self.assertFalse(should_enable_auto_merge("needs-review", {"auto_merge": None}))
        self.assertFalse(should_enable_auto_merge("unreviewable", {"auto_merge": None}))

    def test_not_enabled_twice(self):
        self.assertFalse(should_enable_auto_merge("mergeable", {"auto_merge": {"merge_method": "squash"}}))


class FakeGitHub:
    def __init__(self, files, later=None, later_from=2, labels=(), events=(), admins=(), comments=(),
                 graphql_error=None, changed_files=None):
        self.files = files
        self.later = later or {}
        self.later_from = later_from
        self.labels = list(labels)
        self.events = list(events)
        self.admins = set(admins)
        self.comments = list(comments)
        self.graphql_error = graphql_error
        self.changed_files = len(files) if changed_files is None else changed_files
        self.pr_reads = 0
        self.calls = []

    def pr(self):
        later = self.later if self.pr_reads >= self.later_from else {}
        return {
            "head": {"sha": "abc"},
            "base": {"ref": later.get("base_ref", "dev"), "sha": later.get("base_sha", "b1")},
            "title": "제목",
            "body": later.get("body", "본문"),
            "labels": [{"name": name} for name in self.labels],
            "changed_files": self.changed_files,
            "number": 7,
            "node_id": "PR_node",
            "auto_merge": None,
        }

    def request(self, method, path, body=None):
        self.calls.append((method, path, body))
        if path == "/pulls/7":
            self.pr_reads += 1
            return self.pr()
        if path.startswith("/issues/7/comments") and method == "POST":
            return {"html_url": "https://example.com/c"}
        if path.startswith("/issues/comments/") and method == "PATCH":
            return {"html_url": "https://example.com/c"}
        if path.startswith("/collaborators/"):
            login = path.split("/")[2]
            return {"permission": "admin" if login in self.admins else "write"}
        return None

    def graphql(self, query, variables):
        self.calls.append(("GRAPHQL", query, variables))
        if self.graphql_error:
            raise self.graphql_error
        return {"data": {"enablePullRequestAutoMerge": {"pullRequest": {"number": 7}}}}

    def paginate(self, path):
        if path == "/pulls/7/files":
            return self.files
        if path == "/issues/7/events":
            return self.events
        if path == "/issues/7/comments":
            return self.comments
        return []

    def statuses(self):
        return [body["state"] for method, path, body in self.calls if path == "/statuses/abc"]

    def removed(self):
        return [path.rsplit("/", 1)[1] for method, path, body in self.calls if method == "DELETE"]

    def auto_merge_calls(self):
        return [call for call in self.calls if call[0] == "GRAPHQL"]

    def last_comment(self):
        return next(body["body"] for method, path, body in reversed(self.calls) if path.startswith("/issues/") and "comments" in path and body)


class PublishTest(unittest.TestCase):
    docs = [{"filename": "docs/a.md", "additions": 1, "deletions": 0, "patch": "@@ -0,0 +1 @@\n+a"}]
    code = [{"filename": "src/main/java/a/A.java", "additions": 1, "deletions": 0, "patch": "@@ -0,0 +1 @@\n+a"}]

    def run_with(self, github, action="", label=""):
        review_module.review_pull_request(github, 7, "abc", True, action, label)

    def sticky(self, state, updated_at="2026-12-06T09:00:00Z", approval=None, base_ref="dev"):
        key = ["abc", base_ref]
        approval = 11 if state == "reviewed" and approval is None else approval
        text = with_verdict(f"{MARKER}\n이전 판정", verdict_data(key, state, approval))
        return {"id": 1, "user": {"login": "github-actions[bot]"}, "body": text, "updated_at": updated_at}

    def labeled(self, login, created_at="2026-12-06T10:00:00Z", event_id=11):
        return {"id": event_id, "event": "labeled", "label": {"name": "reviewed"}, "actor": {"login": login}, "created_at": created_at}

    def test_low_risk_enables_auto_merge_before_success(self):
        github = FakeGitHub(self.docs)
        self.run_with(github)
        self.assertEqual(github.statuses(), ["pending", "success"])
        variables = {"pullRequestId": "PR_node", "expectedHeadOid": "abc"}
        self.assertEqual(github.auto_merge_calls(), [("GRAPHQL", review_module.ENABLE_AUTO_MERGE, variables)])
        success = max(i for i, call in enumerate(github.calls) if call[1] == "/statuses/abc")
        self.assertGreater(success, github.calls.index(github.auto_merge_calls()[0]))
        self.assertEqual(stored_verdict(github.last_comment(), "abc")["state"], "mergeable")

    def test_medium_risk_needs_review_without_auto_merge(self):
        github = FakeGitHub(self.code)
        self.run_with(github)
        self.assertEqual(github.statuses(), ["pending", "failure"])
        self.assertEqual(github.auto_merge_calls(), [])
        self.assertIn(("POST", "/issues/7/labels", {"labels": ["needs-review", "risk:medium"]}), github.calls)

    def test_unseen_changes_are_unreviewable(self):
        github = FakeGitHub(self.docs, changed_files=2)
        self.run_with(github)
        self.assertEqual(github.statuses(), ["pending", "failure"])
        self.assertIn("변경 파일 목록 불완전: 1/2개", github.last_comment())

    def test_base_branch_change_during_judgment_skips_publishing(self):
        github = FakeGitHub(self.docs, later={"base_ref": "main"})
        self.run_with(github)
        self.assertEqual(github.statuses(), ["pending"])
        self.assertEqual(github.auto_merge_calls(), [])

    def test_base_advance_or_body_edit_during_judgment_still_publishes(self):
        for later in ({"base_sha": "b2"}, {"body": "바뀐 본문"}):
            with self.subTest(later=later):
                github = FakeGitHub(self.docs, later=later)
                self.run_with(github)
                self.assertEqual(github.statuses(), ["pending", "success"])

    def test_empty_auto_merge_result_is_logged_as_failure(self):
        github = FakeGitHub(self.docs)
        github.graphql = lambda query, variables: {"data": {"enablePullRequestAutoMerge": {"pullRequest": None}}}
        printed = io.StringIO()
        with contextlib.redirect_stdout(printed):
            self.run_with(github)
        self.assertEqual(github.statuses(), ["pending", "success"])
        self.assertIn("자동 머지 설정 실패: 응답에 요청한 PR이 없음", printed.getvalue())

    def test_auto_merge_failure_does_not_block_publishing(self):
        for error in (OSError("auto merge disabled"), ValueError("bad json")):
            with self.subTest(error=error):
                github = FakeGitHub(self.docs, graphql_error=error)
                self.run_with(github)
                self.assertEqual(github.statuses(), ["pending", "success"])

    def test_unrelated_label_event_does_nothing(self):
        github = FakeGitHub(self.docs)
        self.run_with(github, action="labeled", label="feature")
        self.assertEqual(github.calls, [])

    def test_admin_label_after_verdict_is_reviewed(self):
        github = FakeGitHub(
            self.code, labels=["reviewed", "needs-review", "risk:medium"], events=[self.labeled("boss")],
            admins={"boss"}, comments=[self.sticky("needs-review")],
        )
        self.run_with(github, action="labeled", label="reviewed")
        self.assertEqual(github.statuses(), ["pending", "success"])
        self.assertEqual(github.removed(), ["needs-review"])
        self.assertEqual(stored_verdict(github.last_comment(), "abc")["state"], "reviewed")
        self.assertEqual(stored_verdict(github.last_comment(), "abc")["approval"], 11)
        self.assertIn("관리자 검토 완료", github.last_comment())
        self.assertEqual(len(github.auto_merge_calls()), 1)

    def test_non_admin_label_is_removed(self):
        github = FakeGitHub(
            self.code, labels=["reviewed", "needs-review", "risk:medium"], events=[self.labeled("writer")],
            comments=[self.sticky("needs-review")],
        )
        self.run_with(github, action="labeled", label="reviewed")
        self.assertEqual(github.removed(), ["reviewed"])
        self.assertEqual(github.statuses(), ["pending", "failure"])
        self.assertEqual(github.auto_merge_calls(), [])

    def test_label_without_head_verdict_is_rejected(self):
        github = FakeGitHub(self.code, labels=["reviewed"], events=[self.labeled("boss")], admins={"boss"})
        self.run_with(github, action="labeled", label="reviewed")
        self.assertEqual(github.removed(), ["reviewed"])
        self.assertEqual(github.statuses()[-1], "failure")

    def test_label_after_base_change_is_rejected(self):
        github = FakeGitHub(
            self.code, labels=["reviewed"], events=[self.labeled("boss")], admins={"boss"},
            comments=[self.sticky("needs-review", base_ref="main")],
        )
        self.run_with(github, action="labeled", label="reviewed")
        self.assertEqual(github.removed(), ["reviewed"])
        self.assertEqual(github.statuses()[-1], "failure")

    def test_new_push_removes_reviewed_label(self):
        github = FakeGitHub(
            self.code, labels=["reviewed", "risk:medium"], events=[self.labeled("boss")], admins={"boss"},
            comments=[self.sticky("reviewed")],
        )
        self.run_with(github, action="synchronize")
        self.assertIn("reviewed", github.removed())
        self.assertFalse([c for c in github.calls if c[1] == "/issues/7/events"])
        self.assertEqual(github.statuses()[-1], "failure")

    def test_approved_head_stays_reviewed_on_edit(self):
        github = FakeGitHub(
            self.code, labels=["reviewed", "risk:medium"], events=[self.labeled("boss")], admins={"boss"},
            comments=[self.sticky("reviewed")],
        )
        self.run_with(github, action="edited")
        self.assertEqual(github.removed(), [])
        self.assertEqual(github.statuses(), ["pending", "success"])

    def test_edit_after_cancelled_label_run_accepts_admin_label(self):
        github = FakeGitHub(
            self.code, labels=["reviewed", "needs-review", "risk:medium"], events=[self.labeled("boss")],
            admins={"boss"}, comments=[self.sticky("needs-review")],
        )
        self.run_with(github, action="edited")
        self.assertEqual(github.removed(), ["needs-review"])
        self.assertEqual(github.statuses(), ["pending", "success"])

    def test_unchanged_verdict_keeps_comment_time(self):
        first = FakeGitHub(self.code)
        self.run_with(first)
        comment = {"id": 1, "user": {"login": "github-actions[bot]"}, "body": first.last_comment(),
                   "updated_at": "2026-12-06T09:00:00Z", "html_url": "https://example.com/c"}
        github = FakeGitHub(self.code, labels=["needs-review", "risk:medium"], comments=[comment])
        self.run_with(github, action="edited")
        self.assertFalse([call for call in github.calls if call[0] in ("PATCH", "POST") and "comments" in call[1]])
        self.assertEqual(github.statuses(), ["pending", "failure"])

    def test_removed_label_recomputes_state(self):
        github = FakeGitHub(self.code, labels=["risk:medium"], comments=[self.sticky("reviewed")])
        self.run_with(github, action="unlabeled", label="reviewed")
        self.assertEqual(github.statuses()[-1], "failure")
        self.assertEqual(stored_verdict(github.last_comment(), "abc")["state"], "needs-review")

    def test_label_added_before_verdict_was_written_is_rejected(self):
        github = FakeGitHub(
            self.code, labels=["reviewed", "needs-review", "risk:medium"], events=[self.labeled("boss")], admins={"boss"},
            comments=[self.sticky("needs-review", updated_at="2026-12-06T10:00:30Z")],
        )
        self.run_with(github, action="labeled", label="reviewed")
        self.assertEqual(github.removed(), ["reviewed"])
        self.assertEqual(github.statuses()[-1], "failure")

    def test_relabeled_by_other_admin_event_needs_new_approval(self):
        github = FakeGitHub(
            self.code, labels=["reviewed", "risk:medium"], events=[self.labeled("boss", event_id=12)], admins={"boss"},
            comments=[self.sticky("reviewed", updated_at="2026-12-06T10:30:00Z")],
        )
        self.run_with(github, action="edited")
        self.assertEqual(github.removed(), ["reviewed"])
        self.assertEqual(github.statuses()[-1], "failure")

    def test_success_is_withheld_when_reviewed_label_disappears(self):
        github = FakeGitHub(
            self.code, labels=["reviewed", "risk:medium"], events=[self.labeled("boss")], admins={"boss"},
            comments=[self.sticky("needs-review")],
        )
        original = github.pr

        def pr_without_label_later():
            value = original()
            if github.pr_reads >= 3:
                value["labels"] = []
            return value

        github.pr = pr_without_label_later
        self.run_with(github, action="labeled", label="reviewed")
        self.assertEqual(github.auto_merge_calls(), [])
        self.assertEqual(github.statuses(), ["pending"])

    def test_success_is_withheld_when_label_is_removed_while_enabling_auto_merge(self):
        github = FakeGitHub(
            self.code, labels=["reviewed", "needs-review", "risk:medium"], events=[self.labeled("boss")],
            admins={"boss"}, comments=[self.sticky("needs-review")],
        )
        original = github.graphql

        def graphql_then_unlabel(query, variables):
            github.labels = []
            return original(query, variables)

        github.graphql = graphql_then_unlabel
        self.run_with(github, action="labeled", label="reviewed")
        self.assertEqual(len(github.auto_merge_calls()), 1)
        self.assertEqual(github.statuses(), ["pending"])

    def test_base_branch_change_while_posting_skips_auto_merge(self):
        github = FakeGitHub(self.docs, later={"base_ref": "main"}, later_from=3)
        self.run_with(github)
        self.assertEqual(github.auto_merge_calls(), [])
        self.assertEqual(github.statuses(), ["pending"])


if __name__ == "__main__":
    unittest.main()
