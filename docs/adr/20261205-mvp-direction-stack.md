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

## Follow-up (2026-12-06, #9 Codex 연결)

| Decision | Reason |
|---|---|
| 입력 한도는 developer·user 메시지 전체 100KB. 고정 부분과 전체 파일 이름 목록 자리를 먼저 빼고, diff는 파일 단위로 남은 한도에 들어가는 것만 넣고 나머지는 "잘린 파일" 목록으로 보냄. 고정 부분만으로 넘으면 리뷰 불가 | 큰 생성 파일 하나 때문에 나머지 리뷰를 잃지 않게 |
| 잘린 파일이 있으면 코드가 `risk_raise`를 high로 강제(사람 리뷰 필요) | 확인하지 못한 diff가 있으면 자동 머지하지 않음(fail closed). 모델 판단에 맡기지 않음 |
| patch가 없거나 빈 파일(바이너리 포함, 순수 이름 변경만 예외), 받은 파일 수가 PR의 `changed_files`와 다르면(목록 3,000개 상한) Codex를 부르지 않고 리뷰 불가 | 모델이 보지 못한 변경을 확인한 것처럼 넘기지 않음. 이미지만 바꾼 PR도 사람이 `reviewed`로 통과시킨다 |
| 게시 모드에서 시작할 때 `risk-gate`를 pending으로 바꾸고, 차단 판정의 failure는 코멘트 게시 전에 먼저 기록. 모델 호출 뒤 head가 바뀌었으면 게시하지 않음 | 재실행 중이나 게시 실패 시 예전 success가 남지 않게 |
| 응답 검증은 `schema.json`을 읽는 작은 검증기로 직접 함(타입·enum·필드 일치) | strict 스키마를 믿더라도 표준 라이브러리만으로 한 곳에서 계약을 확인 |
| 인라인 지적은 변경 후 파일 줄(RIGHT)만, hunk의 추가·문맥 줄에 달 수 있음. 같은 head에 봇의 인라인 리뷰가 있으면 다시 달지 않고 이번 판정의 줄 지적을 고정 코멘트에 나열 | 422 오류와 `edited` 이벤트의 중복 리뷰를 막으면서 새 지적을 잃지 않게 |
| 출력 토큰 상한 16000(추론 포함), 호출 시간 제한 300초, 워크플로 10분 | medium 추론과 JSON 출력을 담을 여유 |

기각: 경로 점수 LOW/MEDIUM의 자동 머지를 모델과 독립된 조건으로만 결정(Codex 리뷰 1회차 지적). MEDIUM 자동 머지와 "모델은 올리기만" 원칙은 앞 Follow-up에서 정한 설계이며, 프롬프트 주입으로 모델이 지적을 빠뜨릴 위험은 경로 점수 하한과 CI로 받친다.

주의: `edited` 이벤트(본문 수정)마다 Codex를 다시 부른다. 비용이 문제가 되면 같은 head·같은 본문이면 건너뛰도록 바꾼다.
