import re
from fnmatch import fnmatchcase

GRADE_SIGNAL = {"low": "green", "medium": "orange", "high": "red"}
RAISE_SIGNAL = {"none": "green", "medium": "orange", "high": "red"}
SEVERITY_SIGNAL = {"minor": "green", "suggestion": "orange", "blocking": "red"}
SIGNAL_RANK = {"green": 0, "orange": 1, "red": 2}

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
