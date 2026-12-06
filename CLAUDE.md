# jboard

백엔드·인프라·미들웨어 기술 글 RSS 수집·검색 서비스.

## 작업 흐름

- 브랜치는 `dev`에서 `feature/<이슈번호>-<짧은설명>`으로 만들고, PR은 `dev`로 연다. `main`은 릴리스 PR 전용이다.
- 한 이슈를 리뷰하기 좋은 크기의 PR 여러 개로 나눈다.
- 앞 PR의 변경 위에서 이어지는 작업은 `gh stack`으로 쌓는다.
  1. `gh stack init --base dev <첫 브랜치>`로 시작하고, 다음 브랜치는 그 위에서 `gh stack add <브랜치>`로 만든다.
  2. PR은 브랜치마다 `gh pr create --base <바로 아래 브랜치>`로 템플릿과 라벨을 채워 연다.
  3. `gh stack link <맨 아래 PR> ... <맨 위 PR>`로 GitHub에서 스택으로 묶는다.
  4. 아래 PR이 머지되면 `gh stack sync`로 위 브랜치를 다시 쌓고 push한다.
- PR 본문은 `.github/pull_request_template.md`의 모든 항목을 채운다. 리뷰 파이프라인과 사람 리뷰가 이 내용을 근거로 판단한다.
- PR을 열 때 변경 유형 라벨(`gh label list`로 확인)을 붙인다. `risk:*`, `needs-review`, `unreviewable`은 리뷰 파이프라인이, `reviewed`는 관리자가 붙인다.
- 커밋에는 변경한 파일을 경로로 지정해 추가한다.
- API 키 같은 비밀값과 `.env` 파일(`.env.example` 제외)은 어떤 경우에도 커밋하지 않는다. 비밀값은 환경변수나 GitHub secret으로만 다룬다.
- 문서, PR, 커밋 메시지는 한국어로 쓴다.
- PR을 열기 전에 `./gradlew build`가 통과해야 한다.
- PR을 열기 전에 `hc`로 띄운 Codex에게 리뷰를 받는다. 파일 이름의 `<브랜치>`는 `/`를 `-`로 바꾼 브랜치 이름이다.
  1. 요청을 `.chat/<브랜치>-review-<N>-request.md`에 쓴다: 목적, 범위, 확인 방법, diff 명령, 특히 볼 점, 답변 파일 `.chat/<브랜치>-review-<N>-codex.json`.
  2. Codex와는 `.chat/` 파일로만 주고받는다. 메시지로는 읽을 파일과 답을 쓸 파일 이름만 알린다.
  3. Codex는 `.github/review/prompt.md` 지시대로 `.github/review/schema.json` 형식의 JSON을 쓴다.
  4. `blocking`과 타당한 지적을 고치고, 반영 내용과 반영하지 않은 이유를 `.chat/<브랜치>-review-<N>-claude.md`에 쓴 뒤 다시 요청한다. `blocking`이 없을 때까지, 최대 3회.
  5. 결과를 PR 템플릿 "Codex 리뷰" 항목에 요약한다. 3회 뒤에도 남은 지적은 반영하지 않은 이유와 함께 적는다.
- 설계 결정이 있는 PR은 `docs/adr/<이슈번호>-<짧은설명>.md`를 추가하거나 기존 ADR에 Follow-up을 덧붙이고, PR 템플릿의 ADR 항목에 그 경로를 적는다.

## 코드 규칙

- 코드와 설정 파일은 주석 없이, 이름과 구조로 의도를 드러낸다. 설계 이유는 PR 본문이나 ADR(`docs/adr/`)에 쓴다.
- 디렉터리는 그 안에 들어갈 실제 파일과 함께 만든다.
- Docker 이미지는 arm64를 지원하는 것만 쓴다.
- 출처 상태 판단 기준값(연속 실패 횟수, 휴면 일수 등)은 관리자 설정에서 읽는다. 전체 기본값과 출처별 덮어쓰기가 있다.
