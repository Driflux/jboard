---
issue: 20261205
area: common
summary: 채용용 운영 경험을 1순위로, 백엔드·인프라 기술 글 RSS 수집·검색 서비스 MVP의 범위·스택·인프라를 정함
status: confirmed
date: 2026-12-05
paths: []
related: []
---

# jboard MVP 방향과 기술 결정

## Background

처음 구상은 Claude 아티팩트(HTML)와 학습 노트를 올려 보는 개인 학습 정리 서비스였다. 대화 중 진짜 목적이 "채용 시장에서 요구하는 서비스 운영 경험"으로 드러났다. 혼자만 쓰는 서비스는 실트래픽·장애·데이터 증가가 없어 운영 경험이 쌓이지 않으므로, 공개 서비스로 방향을 바꿨다. 참고 서비스는 promppy(AI 뉴스 수집·요약)이며, UI와 주제(백엔드·인프라·미들웨어 + 개발 관련 AI 뉴스)로 차별화한다.

MVP 범위 밖: AI 요약·등급 분류·중복 묶기, 내부 상세 페이지, X 수집, RSS 없는 사이트 HTML 크롤링, 회원 기능, 학습 노트·아티팩트 기능, 도메인 구입.

## Decision and reasons

| Decision | Reason |
|---|---|
| 1순위는 운영 경험, 학습 정리는 2단계 | 기능 추가 판단 기준을 하나로 두기 위해 |
| 방문자는 로그인 없이 읽기·검색, 쓰기는 관리자 1명 | 회원 기능을 빼서 MVP 범위를 줄임. 실사용자 트래픽은 공개 읽기로 확보 |
| 수집은 RSS/Atom만, 피드당 30분 주기 | 일반 블로그 대부분이 RSS를 제공하고, 블로그 URL에서 RSS 자동 탐색으로 충분 |
| ETag·If-Modified-Since 조건부 요청 + guid/링크 유니크 키로 중복 방지 | 상대 서버와 운영 서버 부담 감소, 304 비율이 수집 효율 지표가 됨. 헤더 미지원 서버 대비로 유니크 키가 최종 방어선 |
| `@Scheduled` + 가상 스레드, 수집 상태는 출처 테이블에 저장 | 피드별 작업이 작고 독립적이라 Spring Batch의 청크·재시작·메타 테이블이 불필요 |
| 웹과 수집기를 한 Spring Boot 앱에 | 빠른 MVP. 분리는 지표로 근거가 생길 때 |
| AI 없이 분류: 피드 단위 카테고리 + 제목 키워드→태그 규칙 | 2단계 AI 분류로 바꿀 때 같은 태그 테이블을 재사용 |
| Java 25 + Spring Boot + Thymeleaf | 학습 목적(Spring), 서버 렌더링으로 SEO와 JS 없이 동작하는 접근성 확보 |
| MySQL 8.4 LTS, 검색은 FULLTEXT ngram | 한글 검색 파서가 내장. 사용자가 InnoDB·인덱스를 학습해 왔고 국내 채용 시장에서 흔함 |
| 공개 화면은 3단 리더(B안), 라이트 기본 + 시스템 다크, WCAG 2.2 AA, 커서 기반 "더 보기" | promppy(다크 터미널 1단 목록)와 확연히 다르게, 탐색과 다시 찾기를 함께 지원. 무한 스크롤은 키보드·스크린리더 사용자에게 불리 |
| 좁은 화면에서는 글 클릭 시 원문으로 이동 | 내부 상세 페이지는 AI 요약과 함께 2단계 |
| 관리자 페이지: 출처 관리, 출처 상태 대시보드, 태그 규칙 관리 | 블로그 폐쇄·계정 삭제처럼 조용히 끊기는 출처를 잡는 것이 실제 운영 과제 |
| 출처 상태: 정상/불안정/끊김/휴면/주소 이전/일시정지, 기준값은 관리자 화면에서 전체 기본값 + 출처별 덮어쓰기 | 릴리스 노트처럼 게시 주기가 긴 출처만 따로 조정 |
| 출처 보관 시에도 수집한 글은 유지 | 오래된 글까지 검색되는 것이 서비스 가치 |
| 알림은 Discord. 끊김 전환 시 즉시, 불안정·휴면은 하루 요약 | 상태가 바뀔 때만 알려 알림 피로를 막음 |
| 모니터링은 Prometheus + Grafana(시스템), 관리자 화면(출처) | 시스템 지표와 출처 단위 비즈니스 상태를 분리 |
| 운영 서버는 저사양 arm64 단일 서버, 공개는 Cloudflare Tunnel 임시 주소 | 비용 0, 포트 개방 불필요. 단일 서버→클라우드 이전 과정 자체가 운영 경험 |
| CI/CD: Actions 빌드·테스트 → arm64 이미지 GHCR → 운영 서버의 self-hosted runner가 compose 배포 | 인바운드 포트나 외부 SSH 노출 없이 배포 |
| 백업: 매일 mysqldump를 Cloudflare R2에 7일 보관, 복구 리허설 | 운영 서버 장애 대비, 복구해 봐야 백업 |
| 일대기·ADR은 docs 폴더 없이 PR과 PR에 링크한 .md로 | 사용자의 기존 작업 방식 |
| 초기 피드는 검증된 후보 80개 중 77개 | 1년 이상 비활성 2개와 비공식 Anthropic 미러 제외, Cloudflare Status는 점검 예정 글을 거름 |

## Rejected alternatives

- **나만 쓰는 비공개 학습 노트 서비스**: 운영 경험이 쌓이지 않음. Obsidian과 기능이 겹침.
- **업타임 모니터, 웹훅 중계 서비스**: 인프라 색은 강하지만 사용자 확보가 어려움(특히 웹훅 중계).
- **Cloudflare Containers에 앱 배포**: (unverified) 디스크가 영구 보존되지 않고, amd64 이미지만 지원하며, 관리형 MySQL/PostgreSQL이 없어 Compose 스택(DB, Prometheus, Grafana)과 맞지 않음. 클라우드 이전이 필요하면 일반 VM(arm64 무료 VM 등)으로.
- **PostgreSQL + pg_trgm**: 로케일에 따라 한글이 동작하지 않을 수 있고 pg_bigm은 공식 이미지에 없음. pgvector 장점은 2단계 AI에서 별도 저장소로 대체 가능.
- **Elasticsearch**: 저사양 운영 서버에 과함. 검색이 실제 병목이 되면 도입.
- **Spring Batch**: 수집 작업에는 과함. 2단계 AI 요약 배치, 인덱스 재구축, 일별 집계에서 검토.
- **React/Next.js 분리 프론트**: 범위가 두 배, SEO 불리.
- **X 스크래핑**: 이용약관 위반이고 자주 차단됨. X는 MVP 이후 공식 종량제 API로(계정 30개 기준 월 약 $20, 추정).
- **HTML 크롤링(RSS 없는 사이트)**: 사이트 구조 변경에 취약, robots/약관 문제. MVP 이후 검토.
- **AI 요약을 MVP에 포함**: 빠른 MVP 우선. (unverified) Haiku로 하루 300건 요약 시 월 약 $2, Batch API면 절반.
- **무한 스크롤**: 접근성 문제로 "더 보기" 버튼 선택.

## Cautions when touching this

- 사용자가 올리는 HTML 아티팩트(2단계)는 반드시 별도 origin + `sandbox="allow-scripts"` iframe으로. 같은 origin에 allow-scripts와 allow-same-origin을 함께 주면 sandbox가 무력화됨(이 세션의 데모에서 확인).
- (unverified) 운영 서버 저장장치가 SD카드라면 DB를 USB SSD로 옮겨야 함. 사양 중 저장장치는 미확인.
- 모든 Docker 이미지는 arm64를 지원해야 함.
- GitHub releases 피드는 ETag만 주고 Last-Modified는 없음(이 세션의 피드 검증에서 확인). 조건부 요청은 받은 헤더만 보내도록.
- 출처 상태 기준값(연속 실패 횟수, 휴면 일수 등)은 코드 상수가 아니라 관리자 설정으로 둔다는 합의가 있음.

## Follow-up (2026-12-06)

PR 리뷰 아키텍처와 브랜치 전략을 정했다.

| Decision | Reason |
|---|---|
| 리뷰 파이프라인은 pr-review-lite를 참고만 하고 직접 만든다. jboard 전용으로 시작해 검증 후 재사용 스킬로 추출 | 사용자의 AI·자동화 역량을 키우는 것이 목적. 처음부터 범용으로 만들면 쓰이지 않을 설정이 늘어남 |
| 리뷰 스크립트는 Python 표준 라이브러리만, Codex는 OpenAI Responses API 직접 호출 + JSON 스키마 강제 | 러너에 설치 단계와 의존성이 없음. 프롬프트·스키마·한도·실패 처리를 직접 다뤄 보기 위해 |
| 코드는 Claude Code 에이전트가 쓰고 리뷰는 Codex가 한다 | 작성과 리뷰를 다른 모델·실행으로 분리 |
| 위험 점수: 민감 경로 72, 일반 동작 코드와 Thymeleaf 템플릿 32, 문서·테스트·CSS 8, 규모 가산. LOW 0–24, MEDIUM 25–69, HIGH 70+ | 템플릿은 피드 내용 출력 시 XSS 위험이 있어 표시 파일로 보지 않음 |
| 민감 경로: `.github/**`·`REVIEW.md`(항상 HIGH), 보안·인증·관리자, DB 마이그레이션, 수집기 HTTP 요청(SSRF), 빌드·Docker·compose·배포, `application*.yml` | 파이프라인이 스스로를 느슨하게 만들지 못하게, 이 서비스의 실제 위험(SSRF, XSS) 반영 |
| 머지 조건: CI 통과 + 전체 신호가 🔴가 아님 → dev로 자동 머지. HIGH나 Codex 🔴 지적은 관리자의 `reviewed` 라벨로 통과. 리뷰 실패 시 자동 머지 안 함 | MEDIUM까지 막으면 자동화 의미가 줄고, Codex 🔴 지적이 안전장치 |
| 브랜치: 기본 브랜치 dev, feature→dev squash 자동 머지, dev→main 릴리스 PR은 항상 사람이 merge commit으로 머지, main push 시 arm64 이미지(`sha-*`, `latest`)를 GHCR로 올리고 배포. hotfix 브랜치 없음 | GITHUB_TOKEN으로 한 자동 머지는 push 워크플로를 시작하지 않으므로 배포를 사람의 릴리스 머지에 묶음. 이슈 자동 닫힘은 기본 브랜치 머지에서만 동작 |
| PR 템플릿(관련 이슈 Closes/Part of, 무엇을·왜, 포함하지 않은 것, 변경 유형, 작성자 판단 위험도(올리기만), 테스트, 먼저 볼 곳, ADR 링크) | 에이전트가 채우는 입력이 Codex 리뷰 품질을 결정 |
| Codex의 사람 리뷰 요약은 PR 본문이 아니라 고정 코멘트 하나를 갱신. 구성: 사람이 봐야 하는 이유, 볼 곳, R 규칙 체크리스트, 직접 해 볼 검증, 영향 범위·되돌리기 | 본문 수정은 edited 이벤트 루프를 만들 수 있음 |
| 이슈 템플릿: 기능, 버그, 장애·운영 (이슈 폼, 빈 이슈 금지) | 장애 기록을 일정한 형식으로 쌓아 운영 경험 자료로 |
| 한 이슈에 여러 PR, 브랜치는 `feature/<이슈>-<설명>`, 의존 PR은 스택 | PR이 커지면 리뷰가 어려움 |

기각: pr-review-lite 설치 후 수정(직접 만들며 배우는 목적에 맞지 않음), Claude Approvals(Team/Enterprise 요금제 필요), 자동 머지 후 workflow_dispatch로 배포 호출(dev/main 분리가 더 단순), GitHub App 토큰(혼자 하는 프로젝트에 과함).

주의: 기본 `GITHUB_TOKEN` 머지는 다른 워크플로를 시작하지 않는다. 혼자 하는 저장소에서 승인 리뷰 필수 규칙을 켜면 모든 PR이 막힌다.

## Follow-up (2026-12-06, #9 설계)

| Decision | Reason |
|---|---|
| `pull_request_target`으로 기본 브랜치의 판정기만 실행, PR 코드는 체크아웃·실행하지 않고 diff는 API로 읽음 | 판정받는 PR이 판정기를 바꿔 스스로 통과하지 못하게 |
| 결과는 커밋 상태 `risk-gate`, dev 필수 체크는 `build-and-test` + `risk-gate`, 통과 시 GitHub 기본 자동 머지(squash) | 워크플로 안에서 CI를 기다리지 않고 브랜치 보호에 머지 판단을 맡김 |
| `reviewed` 라벨은 관리자만 유효, 새 커밋이 오면 자동으로 떼고 재판정 | 검토 뒤 몰래 추가된 변경을 막음 |
| 인라인 지적은 COMMENT 타입 리뷰 하나로, diff 밖 줄 지적은 고정 코멘트로 옮기고 blocking이면 🔴 유지 | 모델의 줄 번호 오류로 지적을 잃지 않게 |
| Codex 호출 실패·스키마 불일치·입력 초과·diff 확인 불가는 리뷰 불가(fail closed) | 확인하지 못했으면 머지하지 않음 |
| 입력 순서: prompt.md → REVIEW.md → 점수 → 제목·본문 → diff → 잘린 파일 | 고정 내용을 앞에 둬 프롬프트 캐시 적중 |
| 의도·아키텍처·테스트 평가는 🟢/🟠까지, 🔴는 줄을 가리키는 blocking 지적이나 risk_raise high에서만 | 모호한 이유로 MEDIUM PR이 막히는 오탐을 줄임 |
| 모델·추론 강도는 저장소 변수(기본 모델 codex-6.2-sol, effort medium), 출력 토큰 상한 | 운영하며 조정 |
| 고정 코멘트 하단에 head 커밋, 모델, 입력·캐시·출력 토큰 | PR별 리뷰 비용 추적 |
| 파일: `.github/review/{review.py, prompt.md, schema.json, tests/}`, `.github/workflows/review.yml`, `REVIEW.md`. PR 4개(score → workflow → codex → automerge) | 프롬프트 변경 이력을 코드와 분리해 남김 |

(unverified) 모델 ID `codex-6.2-sol`은 사용자가 지정한 값이며 API에서 확인하지 않았다.

## Follow-up (2026-12-07, #9 방향 전환: CI Codex 제외, 위험 점수 판정과 자동 머지)

앞 Follow-up의 "Codex는 OpenAI Responses API 직접 호출", "머지 조건: Codex 🔴 지적이 안전장치", "#9 설계"의 Codex 관련 행(인라인 지적, 입력 순서, 모델·토큰 표시)을 대체한다.

| Decision | Reason |
|---|---|
| CI에서 Codex(OpenAI)를 호출하지 않는다. 코드 리뷰는 PR을 열기 전 로컬에서 Codex에게 받고, 결과는 PR 본문에 요약한다 | PR 전에 이미 Codex 리뷰를 하므로 CI 리뷰가 중복. API 크레딧 비용이 듦. ChatGPT 계정 로그인으로 CI를 돌리는 방식은 OpenAI 문서상 공개 저장소에 권장되지 않음 |
| `risk-gate` 판정은 위험 점수(경로 + 변경 규모 가산)만으로: LOW는 mergeable(success, 자동 머지), MEDIUM 이상은 needs-review(failure) | 모델 판단 없이 MEDIUM을 자동 머지하면 의미적 결함을 막을 장치가 CI뿐. 관리자가 PR 본문의 Codex 리뷰 요약을 보고 `reviewed`로 통과시킴 |
| 변경 파일 목록이 PR의 `changed_files`와 다르거나(목록 3,000개 상한), patch가 없거나 비었거나 hunk가 없는 파일(순수 이름 변경 제외), hunk 범위나 추가·삭제 줄 수가 API 수치와 다른 파일이 있으면 unreviewable(failure) | 점수는 경로로 매기지만, 파이프라인이 다 보지 못한 변경(바이너리, 잘린 diff, 빠진 파일)을 LOW로 자동 머지하지 않게(fail closed). 관리자가 `reviewed`로 통과 |
| 판정 시작 시 `risk-gate`를 pending으로 기록. 게시 직전 head sha·base ref가 판정 시작 때와 같은지 확인하고 다르면 게시하지 않음. success 기록 직전에 한 번 더 확인 | 재실행 중이나 게시 실패 시 예전 success가 남지 않게. head·base ref 변경은 synchronize·edited 이벤트를 만들어 그 실행이 다시 판정하므로 pending에 머물지 않음 |
| 판정 입력과 승인의 기준에서 base sha·제목·본문을 뺌(이전 설계는 포함) | PR의 Files changed(파일 API)는 merge base 기준이라 head가 그대로면 dev가 앞서가도 바뀌지 않음. 현재 dev에 합친 결과는 필수 빌드 검사와 브랜치 보호가 맡음. base sha 변경은 이 PR의 이벤트를 만들지 않아, 포함하면 판정 중 dev 머지로 pending이 남고 dev에 머지될 때마다 모든 승인이 풀림. 제목·본문은 모델이 없어 판정에 쓰지 않음 (Codex 리뷰 1회차 지적) |
| 자동 머지, `reviewed` 라벨(admin 확인, 판정 이후 라벨만 인정, 라벨 이벤트 id로 승인 유지, synchronize에서 제거, 성공 직전 재확인), 라벨 이벤트 거르기, concurrency 분리는 PR #18 Codex 리뷰 3회차까지 반영한 설계를 바탕으로 하고, 바로 아래 두 행을 바꾼다 | 아래 소절에 Codex 결과 재사용 부분을 뺀 내용을 옮김 |
| 자동 머지는 success 기록 전에 켬(이전 설계는 기록 후 켬). 켜기 직전과 success 기록 직전에 각각 head·base ref와 승인 라벨 이벤트를 다시 확인 | 켜기 전 확인은 판정 중 대상 브랜치가 main으로 바뀐 PR에 자동 머지를 켜지 않게(Codex 리뷰 3회차 지적), 켠 뒤 확인은 켜는 동안 `reviewed`가 떼어져도 success를 남기지 않게(2회차 지적). 다른 필수 검사가 이미 통과했으면 success 기록 순간 PR이 머지 가능 상태가 되고, GitHub는 그 상태에서 자동 머지 설정을 거부함. 시작 시 pending을 기록했으므로 켜는 시점에는 머지되지 않음 (Codex 리뷰 1회차 지적) |
| 새 승인은 synchronize가 아닌 모든 이벤트에서 판정 기록 시각 < 라벨 시각이면 인정(이전 설계는 labeled 이벤트만) | labeled와 edited는 같은 concurrency 그룹이라 labeled 실행이 취소되면 뒤 edited 실행이 정상 라벨을 떼었음. 조건(admin, 현재 head·base ref의 판정, 시각)은 같음 (Codex 리뷰 1회차 지적) |
| 고정 코멘트 내용이 같으면 고치지 않음 | 코멘트 `updated_at`이 최초 판정 시각으로 남아, 관리자가 본 판정과 같은 판정을 다른 실행이 다시 써서 뒤이은 라벨이 "판정 전 라벨"로 거부되는 경합을 막음 (Codex 리뷰 2회차 지적) |
| 고정 코멘트에는 위험 점수와 판정, "Codex 리뷰: PR 본문 참조" 행을 둔다. 판정 기록은 `{input, state, approval}`(input은 head sha·base ref) | 모델 결과가 없으니 저장할 필요 없음. 승인은 head·base에 묶음 |

### #9 자동 머지와 reviewed 라벨 (PR #18에서 정한 내용, Codex 부분 제외)

- `risk-gate` success(mergeable, reviewed)를 기록하기 직전에 GraphQL `enablePullRequestAutoMerge`(SQUASH, `expectedHeadOid`)로 자동 머지를 켠다. 이미 켜져 있으면 부르지 않고, 실패는 로그만 남긴다. 판정이 나빠져도 켜진 자동 머지는 끄지 않는다(새 head의 `risk-gate`가 pending·failure라 필수 검사가 막음).
- `reviewed`는 이슈 이벤트의 마지막 `reviewed` labeled actor가 collaborator permission `admin`일 때만 인정하고, 아니면 뗀다(triage 권한도 라벨은 붙일 수 있음).
- `reviewed`는 고정 코멘트에 현재 head·base ref의 판정이 있을 때만 인정한다. 새 승인은 synchronize가 아닌 이벤트에서 판정 기록 시각(코멘트 `updated_at`)이 라벨 시각보다 엄격히 앞설 때만(같은 초·누락은 거부). 저장 판정에 승인한 라벨 이벤트 id를 남기고, 다른 이벤트에서는 그 id가 현재 마지막 `reviewed` labeled 이벤트와 같을 때만 유지한다. synchronize에서는 무조건 뗀다.
- 트리거에 labeled, unlabeled를 넣고 job 조건과 코드(`relevant_event`) 모두 `reviewed` 라벨일 때만 진행한다. 다른 라벨 이벤트는 concurrency 그룹을 run id로 분리한다(concurrency는 job 조건보다 먼저 적용되어 `gh pr create --label`의 labeled 이벤트가 진행 중인 opened 판정을 취소할 수 있음).
- 파이프라인이 붙이고 떼는 라벨은 재실행 루프를 만들지 않는다(`GITHUB_TOKEN`이 일으킨 이벤트는 새 워크플로 실행을 만들지 않음).
- 워크플로 권한에 `contents: write`를 추가한다(자동 머지 설정에 필요). PR 코드는 체크아웃·실행하지 않는다.

확인과 GraphQL 요청 사이(수백 ms)에 대상 브랜치가 바뀌는 경합은 남는다. main은 사람이 머지하는 릴리스 PR만 받으므로 받아들이고, main 브랜치 보호에 필수 검사를 두면 함께 막힌다.

상태 게시가 실패하면 `risk-gate`는 pending으로 남아 머지를 막는다. Actions에서 실행을 다시 돌리거나 PR을 다시 이벤트(본문 수정 등)로 판정시켜 복구한다. 자동 머지가 이미 켜져 있으면 다시 켜지 않고 success만 기록한다.

`reviewed`를 뗀 직후 unlabeled 실행의 pending 기록 전까지 몇 초간 예전 success가 남으며, 받아들인다. 저장된 판정은 쓰기 권한자가 코멘트를 고쳐 바꿀 수 있지만 쓰기 권한자는 원래 상태를 쓸 수 있어 새 위험은 아니다.

### CI Codex 호출을 다시 붙이는 방법

PR #17(feature/9-codex)은 닫고 코드는 태그 `archive/9-codex-ci`(원격 브랜치 `feature/9-codex`도 남김)에 보존했다. 비용을 쓰기로 하면:

1. `.github/review/prompt.md`, `.github/review/schema.json`은 로컬 리뷰가 쓰는 파일을 그대로 쓴다(이 PR 위의 local-review PR에서 추가, 없으면 태그에서 복원). `git show archive/9-codex-ci:.github/review/review.py`에서 `build_input`, `request_body`, `run_review`, `parse_response`, `conforms`, `raise_for_truncation`, `place_findings`·`commentable_lines`·`inline_review`, `review_rows`·`human_review_section`·`footer`를 가져온다. 함께 `SCHEMA`(schema.json 로드), `default_branch_file`(기본 브랜치 REVIEW.md 읽기)과 `review_pull_request`의 `run_review` 호출·인라인 리뷰 게시 흐름을 연결한다.
2. `gate`를 모델 결과까지 보는 형태(`overall_signal`)로 되돌릴지, LOW만 자동 머지를 유지하고 Codex 🔴만 추가로 막을지 정한다.
3. 판정 기록에 `outcome`과 모델 입력(제목·본문, base sha)을 다시 넣어 `reviewed` 라벨 이벤트에서 입력이 같으면 모델을 부르지 않고 재사용한다(force push 전 PR #18 head `af445d2`의 `stored_verdict`·`valid_outcome` 참조, PR 타임라인에서 볼 수 있음).
4. `review.yml` Score 단계 env에 `PR_REVIEW_OPENAI_API_KEY: ${{ secrets.PR_REVIEW_OPENAI_API_KEY }}`, `PR_REVIEW_MODEL: ${{ vars.PR_REVIEW_MODEL }}`, `PR_REVIEW_EFFORT: ${{ vars.PR_REVIEW_EFFORT }}`를 넣고 `timeout-minutes`를 10으로 올린다. 저장소 secret `PR_REVIEW_OPENAI_API_KEY`(OpenAI API 키), 변수 `PR_REVIEW_MODEL`(기본 `gpt-6.2-sol`), `PR_REVIEW_EFFORT`(기본 `medium`)를 만든다.
5. 테스트는 태그의 `tests/test_review.py`에서 `SchemaTest`, `InputTest`, `RunReviewTest`, `LineMappingTest`를 가져온다.

## Follow-up (2026-12-07, #9 PR 전 로컬 Codex 리뷰)

| Decision | Reason |
|---|---|
| 코드 리뷰는 PR을 열기 전 로컬에서 `hc`로 띄운 Codex가 한다. 결과는 PR 본문 "Codex 리뷰" 항목(회차, 주요 지적과 반영, 사람이 봐야 하는 이유, Codex가 제안한 먼저 볼 곳, 체크리스트, 직접 해 볼 검증, 영향 범위, 되돌리기. `human_review` 필드와 대응)에 요약 | CI Codex를 빼면서(앞 Follow-up) 사람 리뷰 요약을 고정 코멘트 대신 PR 본문에 둠. 관리자는 이 항목을 보고 `reviewed`를 붙임 |
| Claude와 Codex는 `.chat/` 파일로만 주고받고 메시지로는 파일 이름만 알림. `.chat/`은 git이 무시 | 터미널 붙여넣기로 긴 내용이 잘리거나 섞이지 않게, 회차별 기록을 파일로 남김. 대화 기록은 저장소에 올리지 않음 |
| Codex 지시와 답변 형식은 `.github/review/prompt.md`, `.github/review/schema.json`. 답변은 스키마를 따르는 JSON 파일(`.chat/<브랜치>-review-<N>-codex.json`) | CI Codex를 다시 붙일 때 같은 프롬프트·스키마를 쓰도록(스키마는 태그 `archive/9-codex-ci`와 같음, 프롬프트는 입력 설명만 로컬용으로 바꿈). 형식이 고정되면 PR 본문 요약이 일정해짐 |
| `blocking`이 없을 때까지 반복하되 최대 3회 | 리뷰 루프가 끝나지 않는 것을 막음. 3회차 뒤에도 남은 지적은 PR 본문에 적어 관리자가 판단 |
| `REVIEW.md` 머리말을 "PR 전 Codex 리뷰와 사람 리뷰가 함께 쓰는 규칙"으로 고침 | CI 파이프라인이 더 이상 REVIEW.md를 읽지 않음 |

`prompt.md`의 출력 절은 로컬(답변 파일)과 API 응답을 함께 적어 두었다. CI Codex를 다시 붙이면 "입력" 절에 CI가 메시지로 넣는 순서(REVIEW.md → 점수 → 제목·본문 → diff → 잘린 파일)를 덧붙인다.

## Follow-up (2026-12-07, 비밀값 파일 차단)

| 결정 | 이유 |
|---|---|
| PR에 `.env`·`.env.*`(`.env.example` 제외), `.envrc`, `*.pem`, `*.key`, `*.p12`, `*.pfx`, `*.jks`, `*.keystore`, `id_rsa*`, `id_ed25519*`(이 두 SSH 키의 `.pub` 제외) 파일이 추가·수정되거나 이름 변경의 전후 경로에 있으면(대소문자 무시) `risk-gate`를 `forbidden`(failure)으로 막는다. `reviewed` 라벨보다 먼저 판단해 관리자도 통과시킬 수 없다 | 비밀값은 어떤 경우에도 공개 저장소에 올리지 않는다는 사용자 결정. 한 번 올라간 값은 머지 전이라도 PR 브랜치에 남으므로 막는 것은 머지가 아니라 마지막 방어선이다 |
| 변경 파일 목록이 PR의 `changed_files`보다 적으면 `reviewed` 라벨로도 통과하지 않는다 | 받지 못한 파일에 금지 파일이 있을 수 있다 (Codex 리뷰 1회차 지적) |
| `.gitignore`는 대소문자를 구분하므로(`core.ignoreCase=false`일 때) `SERVER.PEM` 같은 이름은 무시되지 않을 수 있다. 기준은 판정기이고 `.gitignore`는 실수를 줄이는 보조 계층이다 | 두 계층을 완전히 맞추려면 대소문자 조합 패턴이 필요해 `.gitignore`가 읽기 어려워짐 (Codex 리뷰 2회차 지적) |
| 공개 인증서도 `.pem`이면 막는다. 공개 키는 `.pub`, 인증서는 `.crt`로 둔다 | 이름만으로 공개·비밀을 가릴 수 없어 막는 쪽을 택함 |
| 파일 삭제는 막지 않는다 | 잘못 올라간 파일을 지우는 PR은 통과해야 한다. 이미 노출된 값은 폐기·재발급해야 한다 |
| 같은 패턴을 `.gitignore`에도 넣고, GitHub secret scanning push protection을 켠다 | 판정기는 파일 이름만 본다. 일반 파일 안에 들어간 키 문자열 중 GitHub가 아는 형식은 push protection이 push 단계에서 막는다(모든 문자열을 보장하지는 않음). 판정기는 PR 단계, `.gitignore`는 커밋 단계를 맡는 세 겹 방어 |
| 별도 라벨을 만들지 않는다 | 고정 코멘트와 실패한 `risk-gate` 설명("비밀값 파일 포함")으로 충분하고, 머지를 막는 것은 필수 검사다 |
