import argparse
import json
import os
import re
import sys
import urllib.parse
import urllib.request
from fnmatch import fnmatchcase

GRADE_SIGNAL = {"low": "green", "medium": "orange", "high": "red"}
RAISE_SIGNAL = {"none": "green", "medium": "orange", "high": "red"}
SEVERITY_SIGNAL = {"minor": "green", "suggestion": "orange", "blocking": "red"}
SIGNAL_RANK = {"green": 0, "orange": 1, "red": 2}

API = "https://api.github.com"
BOT_LOGIN = "github-actions[bot]"
MARKER = "<!-- jboard-review -->"
STATUS_CONTEXT = "risk-gate"
SIGNAL_ICON = {"green": "🟢", "orange": "🟠", "red": "🔴"}
STATE_STATUS = {
    "mergeable": ("success", "자동 머지 가능"),
    "needs-review": ("failure", "사람 리뷰 필요"),
    "unreviewable": ("failure", "리뷰 불가"),
    "reviewed": ("success", "관리자 검토 완료"),
}
NO_FINDINGS = {
    "intent": {"signal": "green", "note": ""},
    "architecture": {"signal": "green", "note": ""},
    "tests": {"signal": "green", "note": ""},
    "findings": [],
    "risk_raise": {"grade": "none", "reason": ""},
}

REVIEWED_LABEL = "reviewed"
STATE_LABELS = {"needs-review", "unreviewable"}
PIPELINE_LABELS = {f"risk:{grade}" for grade in GRADE_SIGNAL} | STATE_LABELS

PIPELINE_PATTERNS = (".github/*", "REVIEW.md")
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


def overall_signal(risk, review):
    signals = [GRADE_SIGNAL[risk["grade"]]]
    if review is not None:
        signals += [review[key]["signal"] for key in ("intent", "architecture", "tests")]
        signals += [SEVERITY_SIGNAL[finding["severity"]] for finding in review["findings"]]
        signals.append(RAISE_SIGNAL[review["risk_raise"]["grade"]])
    return max(signals, key=SIGNAL_RANK.__getitem__)


def gate(risk, review, *, reviewed=False):
    if reviewed:
        return "reviewed"
    if review is None:
        return "unreviewable"
    if overall_signal(risk, review) == "red":
        return "needs-review"
    return "mergeable"


def pipeline_labels(risk, state):
    return {f"risk:{risk['grade']}"} | ({state} & STATE_LABELS)


def label_changes(current, desired):
    return desired - current, (current & PIPELINE_LABELS) - desired


def cell(text):
    return text.replace("|", "\\|").replace("\n", " ")


def render(risk, review, state, head):
    signal = overall_signal(risk, review)
    reasons = "<br>".join(cell(text) for _, text in risk["reasons"]) or "변경 없음"
    return "\n".join([
        MARKER,
        f"## {SIGNAL_ICON[signal]} {STATE_STATUS[state][1]} · 위험 {risk['score']}/100 ({risk['grade'].upper()})",
        "",
        "| 항목 | 신호 | 내용 |",
        "|---|---|---|",
        f"| 위험 | {SIGNAL_ICON[GRADE_SIGNAL[risk['grade']]]} | {reasons} |",
        "| Codex 리뷰 | ⚪ | 아직 연결 전 |",
        "",
        f"<sub>head {head[:7]}</sub>",
    ])


class GitHub:
    def __init__(self, repo, token):
        self.repo = repo
        self.token = token

    def request(self, method, path, body=None):
        request = urllib.request.Request(
            f"{API}/repos/{self.repo}{path}",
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


def review_pull_request(github, number, head, post):
    pr = github.request("GET", f"/pulls/{number}")
    if pr["head"]["sha"] != head:
        print(f"head가 {pr['head']['sha'][:7]}로 바뀌어 {head[:7]} 판정을 건너뜁니다")
        return
    files = github.paginate(f"/pulls/{number}/files")
    risk = score(files)
    review = NO_FINDINGS
    state = gate(risk, review)
    add, remove = label_changes({label["name"] for label in pr["labels"]}, pipeline_labels(risk, state))
    body = render(risk, review, state, head)
    status, description = STATE_STATUS[state]
    print(f"PR #{number} · {risk['score']}/100 · {risk['grade']} · {state} · +{sorted(add)} -{sorted(remove)}")
    if not post:
        print(body)
        return
    if add:
        github.request("POST", f"/issues/{number}/labels", {"labels": sorted(add)})
    for name in sorted(remove):
        github.request("DELETE", f"/issues/{number}/labels/{urllib.parse.quote(name, safe='')}")
    existing = sticky_comment(github, number)
    if existing:
        comment = github.request("PATCH", f"/issues/comments/{existing['id']}", {"body": body})
    else:
        comment = github.request("POST", f"/issues/{number}/comments", {"body": body})
    github.request("POST", f"/statuses/{head}", {
        "state": status,
        "context": STATUS_CONTEXT,
        "description": description,
        "target_url": comment["html_url"],
    })


def main(argv=None):
    parser = argparse.ArgumentParser(prog="review.py")
    commands = parser.add_subparsers(dest="command", required=True)
    github_command = commands.add_parser("github")
    github_command.add_argument("--repo", required=True)
    github_command.add_argument("--pr", type=int, required=True)
    github_command.add_argument("--head", required=True)
    github_command.add_argument("--post", action="store_true")
    args = parser.parse_args(argv)
    review_pull_request(GitHub(args.repo, os.environ["GH_TOKEN"]), args.pr, args.head, args.post)
    return 0


if __name__ == "__main__":
    sys.exit(main())
