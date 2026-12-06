import argparse
import http.client
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from fnmatch import fnmatchcase

GRADE_SIGNAL = {"low": "green", "medium": "orange", "high": "red"}

API = "https://api.github.com"
BOT_LOGIN = "github-actions[bot]"
MARKER = "<!-- jboard-review -->"
STATUS_CONTEXT = "risk-gate"
SIGNAL_ICON = {"green": "🟢", "orange": "🟠", "red": "🔴"}
STATE_STATUS = {
    "mergeable": ("success", "자동 머지 가능"),
    "needs-review": ("failure", "사람 리뷰 필요"),
    "unreviewable": ("failure", "diff 확인 불가"),
    "reviewed": ("success", "관리자 검토 완료"),
    "forbidden": ("failure", "비밀값 파일 포함"),
}
STATE_SIGNAL = {
    "mergeable": "green", "reviewed": "green", "needs-review": "red", "unreviewable": "red", "forbidden": "red",
}
HUNK_HEADER = re.compile(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")

REVIEWED_LABEL = "reviewed"
LABEL_ACTIONS = {"labeled", "unlabeled"}
AUTO_MERGE_STATES = {"mergeable", "reviewed"}
VERDICT_PATTERN = re.compile(r"\n<!-- jboard-review-verdict ([^\n]+) -->\Z")
COMMENT_LIMIT = 65_536
ENABLE_AUTO_MERGE = (
    "mutation($pullRequestId: ID!, $expectedHeadOid: GitObjectID!) {"
    " enablePullRequestAutoMerge(input: {pullRequestId: $pullRequestId, expectedHeadOid: $expectedHeadOid,"
    " mergeMethod: SQUASH}) { pullRequest { number } }"
    " }"
)
STATE_LABELS = {"needs-review", "unreviewable"}
PIPELINE_LABELS = {f"risk:{grade}" for grade in GRADE_SIGNAL} | STATE_LABELS

PIPELINE_PATTERNS = (".github/*", "REVIEW.md")
FORBIDDEN_NAMES = (
    ".env", ".env.*", ".envrc", "*.pem", "*.key", "*.p12", "*.pfx", "*.jks", "*.keystore", "id_rsa*", "id_ed25519*",
)
ALLOWED_NAMES = (".env.example", "id_rsa*.pub", "id_ed25519*.pub")
SENSITIVE_PATTERNS = (
    "*/db/migration/*",
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle/*",
    "gradlew",
    "gradlew.bat",
    "Dockerfile",
    "*/Dockerfile",
    "compose*.yaml",
    "compose*.yml",
    "*application*.yml",
    "*application*.yaml",
    "*application*.properties",
)
SENSITIVE_WORDS = {
    "security", "auth", "authentication", "login", "admin",
    "collector", "fetch", "fetcher", "deploy", "deployment",
}
LIGHT_PATTERNS = ("*.md", "docs/*", "src/test/*", "*.css", "*.svg", "*.png")

SENSITIVE_POINTS = 72
BEHAVIOR_POINTS = 32
LIGHT_POINTS = 8
CHURN_LIMIT, CHURN_POINTS = 200, 12
FILE_LIMIT, FILE_POINTS = 10, 10
INCOMPLETE_POINTS = 24
HIGH_FLOOR, MEDIUM_FLOOR = 70, 25


def words(path):
    return {word.lower() for word in re.findall(r"[A-Z]?[a-z]+|[A-Z]+(?![a-z])", path)}


def matches(path, patterns):
    return any(fnmatchcase(path, pattern) for pattern in patterns)


def classify(path):
    if matches(path, PIPELINE_PATTERNS):
        return "pipeline"
    if matches(path, SENSITIVE_PATTERNS) or words(path) & SENSITIVE_WORDS:
        return "sensitive"
    if matches(path, LIGHT_PATTERNS):
        return "light"
    return "behavior"


def incomplete(file):
    return "patch" not in file and file.get("additions", 0) + file.get("deletions", 0) > 0


def hunks(patch):
    parsed = []
    for text in patch.split("\n"):
        header = HUNK_HEADER.match(text)
        if header:
            parsed.append({"old": int(header.group(2) or 1), "new": int(header.group(4) or 1), "lines": []})
        elif parsed:
            parsed[-1]["lines"].append(text)
    return parsed


def patch_matches(patch, additions, deletions):
    parsed = hunks(patch)
    if not parsed:
        return False
    added = deleted = 0
    for hunk in parsed:
        old, new = hunk["old"], hunk["new"]
        for text in hunk["lines"]:
            if text.startswith("+"):
                new, added = new - 1, added + 1
            elif text.startswith("-"):
                old, deleted = old - 1, deleted + 1
            elif text.startswith(" "):
                old, new = old - 1, new - 1
        if (old, new) != (0, 0):
            return False
    return (added, deleted) == (additions, deletions)


def missing_diff(file):
    patch = file.get("patch")
    if not patch:
        return not (file.get("status") == "renamed" and file.get("changes", 0) == 0)
    return not patch_matches(patch, file.get("additions", 0), file.get("deletions", 0))


def score(files):
    paths = [p for f in files for p in (f["filename"], f.get("previous_filename")) if p]
    kinds = {}
    for path in paths:
        kinds.setdefault(classify(path), path)

    reasons = []
    if "pipeline" in kinds:
        reasons.append((SENSITIVE_POINTS, f"리뷰 파이프라인·규칙 변경: {kinds['pipeline']}"))
    elif "sensitive" in kinds:
        reasons.append((SENSITIVE_POINTS, f"민감 경로 변경: {kinds['sensitive']}"))
    elif "behavior" in kinds:
        reasons.append((BEHAVIOR_POINTS, f"동작 코드·설정 변경: {kinds['behavior']}"))
    elif files:
        reasons.append((LIGHT_POINTS, "문서·테스트·스타일만 변경"))

    churn = sum(f.get("additions", 0) + f.get("deletions", 0) for f in files)
    if churn > CHURN_LIMIT:
        reasons.append((CHURN_POINTS, f"변경 {CHURN_LIMIT}줄 초과 ({churn}줄)"))
    if len(files) > FILE_LIMIT:
        reasons.append((FILE_POINTS, f"파일 {FILE_LIMIT}개 초과 ({len(files)}개)"))
    unreadable = [f["filename"] for f in files if incomplete(f)]
    if unreadable:
        reasons.append((INCOMPLETE_POINTS, f"diff 확인 불가: {', '.join(unreadable)}"))

    value = min(100, sum(points for points, _ in reasons))
    if "pipeline" in kinds:
        value = max(value, HIGH_FLOOR)
    grade = "high" if value >= HIGH_FLOOR else "medium" if value >= MEDIUM_FLOOR else "low"
    return {"score": value, "grade": grade, "reasons": reasons}


def unseen_changes(pr, files):
    if len(files) != pr["changed_files"]:
        return f"변경 파일 목록 불완전: {len(files)}/{pr['changed_files']}개"
    unreadable = [f["filename"] for f in files if missing_diff(f)]
    if unreadable:
        return f"diff 확인 불가: {', '.join(unreadable)}"
    return None


def secret_like(path):
    name = os.path.basename(path).lower()
    return matches(name, FORBIDDEN_NAMES) and not matches(name, ALLOWED_NAMES)


def forbidden_files(files):
    paths = [
        path
        for f in files if f.get("status") != "removed"
        for path in (f["filename"], f.get("previous_filename") if f.get("status") == "renamed" else None)
        if path
    ]
    return [path for path in paths if secret_like(path)]


def files_listed(pr, files):
    return len(files) == pr["changed_files"]


def gate(risk, unseen=None, *, reviewed=False, forbidden=(), listed=True):
    if forbidden:
        return "forbidden"
    if not listed:
        return "unreviewable"
    if reviewed:
        return "reviewed"
    if unseen:
        return "unreviewable"
    if risk["grade"] != "low":
        return "needs-review"
    return "mergeable"


def pipeline_labels(risk, state):
    return {f"risk:{risk['grade']}"} | ({state} & STATE_LABELS)


def label_changes(current, desired):
    return desired - current, (current & PIPELINE_LABELS) - desired


def is_reviewed_label(name):
    return (name or "").lower() == REVIEWED_LABEL


def reviewed_label_name(pr):
    return next((item["name"] for item in pr["labels"] if is_reviewed_label(item["name"])), None)


def relevant_event(action, label):
    return action not in LABEL_ACTIONS or is_reviewed_label(label)


def last_reviewed_labeling(events):
    labelings = [
        event
        for event in events
        if event.get("event") == "labeled" and is_reviewed_label((event.get("label") or {}).get("name"))
    ]
    return labelings[-1] if labelings else None


def accept_reviewed(action, approval, stored, verdict_at, pr):
    if action == "synchronize" or approval is None or stored is None:
        return False
    if stored["input"] != list(review_input(pr)):
        return False
    if stored["state"] == "reviewed" and stored["approval"] is not None and stored["approval"] == approval.get("id"):
        return True
    labeled_at = approval.get("created_at") or ""
    return bool(verdict_at) and bool(labeled_at) and verdict_at < labeled_at


def should_enable_auto_merge(state, pr):
    return state in AUTO_MERGE_STATES and not pr.get("auto_merge")


def verdict_data(review_key, state, approval):
    data = {"input": list(review_key), "state": state, "approval": approval}
    text = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
    escaped = text.replace(">", "\\u003e")
    return f"<!-- jboard-review-verdict {escaped} -->"


def with_verdict(body, data):
    return f"{body}\n{data}" if len(body) + len(data) < COMMENT_LIMIT else body


def stored_verdict(body, head):
    found = VERDICT_PATTERN.search(body or "")
    if not found:
        return None
    try:
        data = json.loads(found.group(1))
    except ValueError:
        return None
    if not isinstance(data, dict) or set(data) != {"input", "state", "approval"}:
        return None
    key, state, approval = data["input"], data["state"], data["approval"]
    if not (isinstance(key, list) and len(key) == 2 and key[0] == head and isinstance(state, str)):
        return None
    if not isinstance(approval, (int, type(None))) or isinstance(approval, bool):
        return None
    return data if state in STATE_STATUS else None


def cell(text):
    return text.replace("|", "\\|").replace("\n", " ")


def render(risk, unseen, state, head, forbidden=()):
    reasons = "<br>".join(cell(text) for _, text in risk["reasons"]) or "변경 없음"
    lines = [
        MARKER,
        f"## {SIGNAL_ICON[STATE_SIGNAL[state]]} {STATE_STATUS[state][1]} · 위험 {risk['score']}/100 ({risk['grade'].upper()})",
        "",
    ]
    if forbidden:
        lines += [f"비밀값으로 보이는 파일은 올릴 수 없습니다. `reviewed` 라벨로도 통과하지 않습니다: {', '.join(forbidden)}", ""]
    if unseen:
        lines += [unseen, ""]
    lines += [
        "| 항목 | 신호 | 내용 |",
        "|---|---|---|",
        f"| 위험 | {SIGNAL_ICON[GRADE_SIGNAL[risk['grade']]]} | {reasons} |",
        "| Codex 리뷰 | ⚪ | PR을 열기 전 로컬에서 받음. PR 본문 참조 |",
        "",
        f"<sub>head {head[:7]}</sub>",
    ]
    return "\n".join(lines)


class GitHub:
    def __init__(self, repo, token):
        self.repo = repo
        self.token = token

    def request(self, method, path, body=None):
        return self.call(method, f"{API}/repos/{self.repo}{path}", body)

    def graphql(self, query, variables):
        return self.call("POST", f"{API}/graphql", {"query": query, "variables": variables})

    def call(self, method, url, body=None):
        request = urllib.request.Request(
            url,
            method=method,
            data=None if body is None else json.dumps(body).encode(),
            headers={
                "Accept": "application/vnd.github+json",
                "Authorization": f"Bearer {self.token}",
                "X-GitHub-Api-Version": "2022-11-28",
            },
        )
        with urllib.request.urlopen(request, timeout=30) as response:
            data = response.read()
        return json.loads(data) if data else None

    def paginate(self, path):
        items, page = [], 1
        while True:
            batch = self.request("GET", f"{path}?per_page=100&page={page}")
            items += batch
            if len(batch) < 100:
                return items
            page += 1


def sticky_comment(github, number):
    for comment in github.paginate(f"/issues/{number}/comments"):
        if comment["user"]["login"] == BOT_LOGIN and comment["body"].startswith(MARKER):
            return comment
    return None


def set_status(github, head, state, description, target_url=None):
    body = {"state": state, "context": STATUS_CONTEXT, "description": description}
    if target_url:
        body["target_url"] = target_url
    github.request("POST", f"/statuses/{head}", body)


def remove_label(github, number, name):
    github.request("DELETE", f"/issues/{number}/labels/{urllib.parse.quote(name, safe='')}")


def is_admin(github, login):
    try:
        data = github.request("GET", f"/collaborators/{urllib.parse.quote(login, safe='')}/permission")
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return False
        raise
    return data.get("permission") == "admin"


def admin_approval(github, number):
    labeling = last_reviewed_labeling(github.paginate(f"/issues/{number}/events"))
    login = ((labeling or {}).get("actor") or {}).get("login")
    return labeling if login and labeling.get("id") and is_admin(github, login) else None


def enable_auto_merge(github, pr):
    variables = {"pullRequestId": pr["node_id"], "expectedHeadOid": pr["head"]["sha"]}
    try:
        data = github.graphql(ENABLE_AUTO_MERGE, variables) or {}
    except (OSError, ValueError, http.client.HTTPException) as error:
        print(f"자동 머지 설정 실패: {type(error).__name__} {error}")
        return
    result = ((data.get("data") or {}).get("enablePullRequestAutoMerge") or {}).get("pullRequest") or {}
    if data.get("errors") or result.get("number") != pr["number"]:
        print(f"자동 머지 설정 실패: {data.get('errors') or '응답에 요청한 PR이 없음'}")
    else:
        print(f"PR #{pr['number']} squash 자동 머지 설정")


def review_input(pr):
    return pr["head"]["sha"], pr["base"]["ref"]


def input_unchanged(github, number, pr):
    return review_input(github.request("GET", f"/pulls/{number}")) == review_input(pr)


def approval_unchanged(github, number, pr, approval):
    latest = github.request("GET", f"/pulls/{number}")
    if review_input(latest) != review_input(pr):
        return False
    if approval is None:
        return True
    current = admin_approval(github, number) if reviewed_label_name(latest) else None
    return current is not None and current["id"] == approval["id"]


def review_pull_request(github, number, head, post, action="", label=""):
    if not relevant_event(action, label):
        print(f"{action} {label} 이벤트는 판정과 무관해 건너뜁니다")
        return
    pr = github.request("GET", f"/pulls/{number}")
    if pr["head"]["sha"] != head:
        print(f"head가 {pr['head']['sha'][:7]}로 바뀌어 {head[:7]} 판정을 건너뜁니다")
        return
    if post:
        set_status(github, head, "pending", "판정 중")
    label_name = reviewed_label_name(pr)
    previous = sticky_comment(github, number) or {}
    stored = stored_verdict(previous.get("body"), head)
    approval = admin_approval(github, number) if label_name and action != "synchronize" else None
    reviewed = accept_reviewed(action, approval, stored, previous.get("updated_at"), pr)
    approval = approval if reviewed else None
    if post and label_name and not reviewed:
        remove_label(github, number, label_name)
    files = github.paginate(f"/pulls/{number}/files")
    risk = score(files)
    unseen = unseen_changes(pr, files)
    if not input_unchanged(github, number, pr):
        print(f"판정 중 PR 입력이 바뀌어 {head[:7]} 판정을 게시하지 않습니다")
        return
    forbidden = forbidden_files(files)
    state = gate(risk, unseen, reviewed=reviewed, forbidden=forbidden, listed=files_listed(pr, files))
    status, description = STATE_STATUS[state]
    add, remove = label_changes({item["name"] for item in pr["labels"]}, pipeline_labels(risk, state))
    body = render(risk, unseen, state, head, forbidden)
    body = with_verdict(body, verdict_data(review_input(pr), state, (approval or {}).get("id")))
    print(f"PR #{number} · {risk['score']}/100 · {risk['grade']} · {state} · +{sorted(add)} -{sorted(remove)}")
    if not post:
        print(body)
        return
    if add:
        github.request("POST", f"/issues/{number}/labels", {"labels": sorted(add)})
    for name in sorted(remove):
        remove_label(github, number, name)
    existing = sticky_comment(github, number)
    if existing and existing["body"] == body:
        comment = existing
    elif existing:
        comment = github.request("PATCH", f"/issues/comments/{existing['id']}", {"body": body})
    else:
        comment = github.request("POST", f"/issues/{number}/comments", {"body": body})
    if should_enable_auto_merge(state, pr) and approval_unchanged(github, number, pr, approval):
        enable_auto_merge(github, pr)
    if status == "success" and not approval_unchanged(github, number, pr, approval):
        print(f"게시 중 PR 입력이나 reviewed 라벨이 바뀌어 {head[:7]} 성공 상태를 기록하지 않습니다")
        return
    set_status(github, head, status, description, comment["html_url"])


def main(argv=None):
    parser = argparse.ArgumentParser(prog="review.py")
    commands = parser.add_subparsers(dest="command", required=True)
    github_command = commands.add_parser("github")
    github_command.add_argument("--repo", required=True)
    github_command.add_argument("--pr", type=int, required=True)
    github_command.add_argument("--head", required=True)
    github_command.add_argument("--post", action="store_true")
    github_command.add_argument("--action", default="")
    github_command.add_argument("--label", default="")
    args = parser.parse_args(argv)
    github = GitHub(args.repo, os.environ["GH_TOKEN"])
    review_pull_request(github, args.pr, args.head, args.post, args.action, args.label)
    return 0


if __name__ == "__main__":
    sys.exit(main())
