import argparse
import base64
import http.client
import json
import os
import re
import sys
import urllib.parse
import urllib.request
from fnmatch import fnmatchcase
from pathlib import Path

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
ASSESSMENTS = (("intent", "의도"), ("architecture", "아키텍처"), ("tests", "테스트"))
SEVERITIES = ("blocking", "suggestion", "minor")
INLINE_MARKER = "<!-- jboard-review-inline -->"

HERE = Path(__file__).resolve().parent
SCHEMA = json.loads((HERE / "schema.json").read_text(encoding="utf-8"))
OPENAI_URL = "https://api.openai.com/v1/responses"
DEFAULT_MODEL = "codex-6.2-sol"
DEFAULT_EFFORT = "medium"
MAX_OUTPUT_TOKENS = 16000
OPENAI_TIMEOUT_SECONDS = 300
INPUT_LIMIT_BYTES = 100_000
JSON_TYPES = {"object": dict, "array": list, "string": str, "integer": int, "null": type(None)}
HUNK_HEADER = re.compile(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")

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


def hunks(patch):
    parsed = []
    for text in patch.split("\n"):
        header = HUNK_HEADER.match(text)
        if header:
            old_count, new_start, new_count = header.group(2), int(header.group(3)), header.group(4)
            parsed.append({"old": int(old_count or 1), "new": int(new_count or 1), "start": new_start, "lines": []})
        elif parsed:
            parsed[-1]["lines"].append(text)
    return parsed


def patch_matches(patch, additions, deletions):
    added = deleted = 0
    for hunk in hunks(patch):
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


class Unreviewable(Exception):
    pass


def conforms(value, schema):
    types = schema["type"] if isinstance(schema["type"], list) else [schema["type"]]
    if not any(isinstance(value, JSON_TYPES[t]) and not isinstance(value, bool) for t in types):
        return False
    if "enum" in schema and value not in schema["enum"]:
        return False
    if isinstance(value, dict):
        properties = schema["properties"]
        return set(value) == set(properties) and all(conforms(value[k], properties[k]) for k in properties)
    if isinstance(value, list):
        return all(conforms(item, schema["items"]) for item in value)
    return True


def size(text):
    return len(text.encode())


def section(title, text):
    return f"## {title}\n\n{text.strip()}"


def diff_block(file):
    return f"### {file['filename']}\n\n````diff\n{file.get('patch', '')}\n````"


def compose(prompt, parts, diffs, truncated):
    sections = parts + [section("diff", "\n\n".join(diffs) or "(diff 없음)")]
    if truncated:
        sections.append(section("한도 초과로 잘린 파일", "\n".join(f"- {path}" for path in truncated)))
    return [
        {"role": "developer", "content": prompt},
        {"role": "user", "content": "\n\n".join(sections)},
    ]


def message_size(messages):
    return sum(size(message["content"]) for message in messages)


def build_input(prompt, rules, risk, pr, files, limit=INPUT_LIMIT_BYTES):
    reasons = "\n".join(f"- +{points} {text}" for points, text in risk["reasons"]) or "- 변경 없음"
    parts = [
        section("리뷰 규칙 (REVIEW.md)", rules),
        section("위험 점수", f"{risk['score']}/100 ({risk['grade'].upper()})\n\n{reasons}"),
        section("PR", f"제목: {pr['title']}\n\n{pr.get('body') or '(본문 없음)'}"),
    ]
    complete = compose(prompt, parts, [diff_block(f) for f in files], [])
    if message_size(complete) <= limit:
        return complete, []
    names = [f["filename"] for f in files]
    used = message_size(compose(prompt, parts, [], names))
    if used > limit:
        raise Unreviewable(f"입력 한도 초과: diff 없이 {used}바이트 (한도 {limit})")
    diffs, truncated = [], []
    for file in files:
        diff = diff_block(file)
        if used + size(diff) + 2 <= limit:
            diffs.append(diff)
            used += size(diff) + 2
        else:
            truncated.append(file["filename"])
    return compose(prompt, parts, diffs, truncated), truncated


def request_body(messages, model, effort):
    return {
        "model": model,
        "input": messages,
        "reasoning": {"effort": effort},
        "max_output_tokens": MAX_OUTPUT_TOKENS,
        "text": {"format": {"type": "json_schema", "name": "pr_review", "strict": True, "schema": SCHEMA}},
    }


def post_json(url, headers, body, timeout):
    request = urllib.request.Request(
        url,
        method="POST",
        data=json.dumps(body).encode(),
        headers={**headers, "Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return json.loads(response.read())


def token_usage(data):
    usage = data.get("usage") or {}
    return {
        "input": usage.get("input_tokens", 0),
        "cached": (usage.get("input_tokens_details") or {}).get("cached_tokens", 0),
        "output": usage.get("output_tokens", 0),
    }


def parse_response(data):
    if data.get("status") != "completed":
        raise Unreviewable(f"Codex 응답 미완료: {data.get('status')}")
    texts = [
        content.get("text")
        for item in data.get("output", [])
        if item.get("type") == "message"
        for content in item.get("content", [])
        if content.get("type") == "output_text"
    ]
    if len(texts) != 1:
        raise Unreviewable("Codex 응답에 결과 텍스트가 없음")
    try:
        review = json.loads(texts[0])
    except (TypeError, ValueError):
        raise Unreviewable("Codex 응답이 JSON이 아님") from None
    if not conforms(review, SCHEMA):
        raise Unreviewable("Codex 응답이 스키마와 다름")
    return review


def raise_for_truncation(review, truncated):
    if not truncated:
        return review
    reason = f"입력 한도로 diff를 넣지 못한 파일: {', '.join(truncated)}"
    return {**review, "risk_raise": {"grade": "high", "reason": reason}}


def run_review(prompt, rules, risk, pr, files, env, send=post_json):
    model = env.get("PR_REVIEW_MODEL") or DEFAULT_MODEL
    effort = env.get("PR_REVIEW_EFFORT") or DEFAULT_EFFORT
    outcome = {"review": None, "reason": None, "model": model, "usage": None}
    try:
        if len(files) != pr["changed_files"]:
            raise Unreviewable(f"변경 파일 목록 불완전: {len(files)}/{pr['changed_files']}개")
        unreadable = [f["filename"] for f in files if missing_diff(f)]
        if unreadable:
            raise Unreviewable(f"diff 확인 불가: {', '.join(unreadable)}")
        messages, truncated = build_input(prompt, rules, risk, pr, files)
        key = env.get("PR_REVIEW_OPENAI_API_KEY")
        if not key:
            raise Unreviewable("PR_REVIEW_OPENAI_API_KEY가 설정되지 않음")
        try:
            data = send(OPENAI_URL, {"Authorization": f"Bearer {key}"}, request_body(messages, model, effort), OPENAI_TIMEOUT_SECONDS)
        except (OSError, ValueError, http.client.HTTPException) as error:
            raise Unreviewable(f"Codex 호출 실패: {type(error).__name__} {error}") from None
        try:
            outcome["usage"] = token_usage(data)
            review = parse_response(data)
        except (AttributeError, TypeError) as error:
            raise Unreviewable(f"Codex 응답 형식 오류: {type(error).__name__}") from None
        outcome["review"] = raise_for_truncation(review, truncated)
    except Unreviewable as error:
        outcome["reason"] = str(error)
    return outcome


def commentable_lines(patch):
    lines = set()
    for hunk in hunks(patch):
        number = hunk["start"]
        for text in hunk["lines"]:
            if text.startswith(("+", " ")):
                lines.add(number)
                number += 1
    return lines


def place_findings(findings, files):
    lines = {f["filename"]: commentable_lines(f.get("patch", "")) for f in files}
    inline, unlocated = [], []
    for finding in findings:
        target = inline if finding["line"] in lines.get(finding["path"], set()) else unlocated
        target.append(finding)
    return inline, unlocated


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


def finding_text(finding):
    icon = SIGNAL_ICON[SEVERITY_SIGNAL[finding["severity"]]]
    rule = f" [{finding['rule']}]" if finding["rule"] else ""
    return f"{icon} **{finding['severity']}**{rule} {finding['body']}"


def human_review_section(summary):
    return [
        "### 사람 리뷰 요약",
        "",
        f"**사람이 봐야 하는 이유**: {summary['why']}",
        "",
        "**볼 곳**",
        *(f"- `{item['path']}:{item['line']}` {item['reason']}" for item in summary["focus"]),
        "",
        "**R 규칙 체크리스트**",
        *(f"- [ ] [{item['rule']}] {item['item']}" for item in summary["checklist"]),
        "",
        "**직접 해 볼 검증**",
        *(f"- {check}" for check in summary["manual_checks"]),
        "",
        f"**영향 범위**: {summary['impact']}",
        "",
        f"**되돌리기**: {summary['rollback']}",
        "",
    ]


def review_rows(review):
    rows = [
        f"| {title} | {SIGNAL_ICON[review[key]['signal']]} | {cell(review[key]['note'])} |"
        for key, title in ASSESSMENTS
    ]
    counts = {severity: 0 for severity in SEVERITIES}
    for finding in review["findings"]:
        counts[finding["severity"]] += 1
    worst = next((s for s in SEVERITIES if counts[s]), "minor")
    tally = " · ".join(f"{severity} {counts[severity]}" for severity in SEVERITIES)
    rows.append(f"| 지적 수 | {SIGNAL_ICON[SEVERITY_SIGNAL[worst]]} | {tally} |")
    if review["risk_raise"]["grade"] != "none":
        raised = review["risk_raise"]
        rows.append(f"| 위험 상향 | {SIGNAL_ICON[RAISE_SIGNAL[raised['grade']]]} | {raised['grade'].upper()}: {cell(raised['reason'])} |")
    return rows


def footer(outcome, head):
    usage = outcome["usage"]
    tokens = f" · 입력 {usage['input']} (캐시 {usage['cached']}) · 출력 {usage['output']} 토큰" if usage else ""
    return f"<sub>head {head[:7]} · 모델 {outcome['model']}{tokens}</sub>"


def render(risk, outcome, state, head, unlocated=(), reposted=()):
    review = outcome["review"]
    signal = overall_signal(risk, review)
    reasons = "<br>".join(cell(text) for _, text in risk["reasons"]) or "변경 없음"
    lines = [
        MARKER,
        f"## {SIGNAL_ICON[signal]} {STATE_STATUS[state][1]} · 위험 {risk['score']}/100 ({risk['grade'].upper()})",
        "",
        review["summary"] if review else f"리뷰 불가: {outcome['reason']}",
        "",
        "| 항목 | 신호 | 내용 |",
        "|---|---|---|",
        f"| 위험 | {SIGNAL_ICON[GRADE_SIGNAL[risk['grade']]]} | {reasons} |",
        *(review_rows(review) if review else []),
        "",
    ]
    if unlocated:
        lines += ["### 위치 확인 불가 지적", ""]
        lines += [f"- `{f['path']}:{f['line']}` {finding_text(f)}" for f in unlocated]
        lines.append("")
    if reposted:
        lines += ["### 이번 판정의 줄 지적 (같은 head의 인라인 리뷰가 이미 있어 다시 달지 않음)", ""]
        lines += [f"- `{f['path']}:{f['line']}` {finding_text(f)}" for f in reposted]
        lines.append("")
    if review and signal == "red":
        lines += human_review_section(review["human_review"])
    lines.append(footer(outcome, head))
    return "\n".join(lines)


def inline_review(head, findings):
    return {
        "commit_id": head,
        "event": "COMMENT",
        "body": f"{INLINE_MARKER}\nCodex 지적 {len(findings)}건",
        "comments": [
            {"path": f["path"], "line": f["line"], "side": "RIGHT", "body": finding_text(f)}
            for f in findings
        ],
    }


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


def inline_review_exists(github, number, head):
    return any(
        (review["user"] or {}).get("login") == BOT_LOGIN
        and review["commit_id"] == head
        and (review["body"] or "").startswith(INLINE_MARKER)
        for review in github.paginate(f"/pulls/{number}/reviews")
    )


def default_branch_file(github, pr, path):
    branch = urllib.parse.quote(pr["base"]["repo"]["default_branch"], safe="")
    content = github.request("GET", f"/contents/{path}?ref={branch}")["content"]
    return base64.b64decode(content).decode()


def set_status(github, head, state, description, target_url=None):
    body = {"state": state, "context": STATUS_CONTEXT, "description": description}
    if target_url:
        body["target_url"] = target_url
    github.request("POST", f"/statuses/{head}", body)


def review_input(pr):
    return pr["head"]["sha"], pr["base"]["ref"], pr["base"]["sha"], pr["title"], pr.get("body")


def input_unchanged(github, number, pr):
    return review_input(github.request("GET", f"/pulls/{number}")) == review_input(pr)


def review_pull_request(github, number, head, post, env):
    pr = github.request("GET", f"/pulls/{number}")
    if pr["head"]["sha"] != head:
        print(f"head가 {pr['head']['sha'][:7]}로 바뀌어 {head[:7]} 판정을 건너뜁니다")
        return
    if post:
        set_status(github, head, "pending", "리뷰 중")
    files = github.paginate(f"/pulls/{number}/files")
    risk = score(files)
    prompt = (HERE / "prompt.md").read_text(encoding="utf-8")
    outcome = run_review(prompt, default_branch_file(github, pr, "REVIEW.md"), risk, pr, files, env)
    if not input_unchanged(github, number, pr):
        print(f"리뷰 중 PR 입력이 바뀌어 {head[:7]} 판정을 게시하지 않습니다")
        return
    review = outcome["review"]
    state = gate(risk, review)
    status, description = STATE_STATUS[state]
    if post and status == "failure":
        set_status(github, head, status, description)
    inline, unlocated = place_findings(review["findings"], files) if review else ([], [])
    reposted = inline if inline and inline_review_exists(github, number, head) else []
    add, remove = label_changes({label["name"] for label in pr["labels"]}, pipeline_labels(risk, state))
    body = render(risk, outcome, state, head, unlocated, reposted)
    print(f"PR #{number} · {risk['score']}/100 · {risk['grade']} · {state} · +{sorted(add)} -{sorted(remove)} · 인라인 {len(inline)}건")
    if not post:
        print(body)
        return
    if add:
        github.request("POST", f"/issues/{number}/labels", {"labels": sorted(add)})
    for name in sorted(remove):
        github.request("DELETE", f"/issues/{number}/labels/{urllib.parse.quote(name, safe='')}")
    if inline and not reposted:
        github.request("POST", f"/pulls/{number}/reviews", inline_review(head, inline))
    existing = sticky_comment(github, number)
    if existing:
        comment = github.request("PATCH", f"/issues/comments/{existing['id']}", {"body": body})
    else:
        comment = github.request("POST", f"/issues/{number}/comments", {"body": body})
    if status == "success" and not input_unchanged(github, number, pr):
        print(f"게시 중 PR 입력이 바뀌어 {head[:7]} 성공 상태를 기록하지 않습니다")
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
    args = parser.parse_args(argv)
    review_pull_request(GitHub(args.repo, os.environ["GH_TOKEN"]), args.pr, args.head, args.post, os.environ)
    return 0


if __name__ == "__main__":
    sys.exit(main())
