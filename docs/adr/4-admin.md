---
issue: 4
area: admin
summary: 관리자 로그인, 출처 관리(등록·수정·일시정지·재개·보관·지금 수집), 태그 규칙 관리, RSS 자동 탐색의 설계
status: confirmed
date: 2026-12-26
paths:
  - src/main/java/io/github/driflux/jboard/admin/**
  - src/main/resources/templates/admin/**
  - src/main/resources/db/migration/V3__add_source_lifecycle.sql
related:
  - docs/adr/20261205-mvp-direction-stack.md
  - docs/adr/2-rss-collector.md
  - docs/adr/3-public-reader.md
---

# 관리자: 로그인, 출처 관리, RSS 자동 탐색, 태그 규칙

## Background

관리자 1명이 출처와 태그 규칙을 화면에서 관리한다(이슈 #4). MVP 방향 ADR에서 쓰기는 관리자 1명, Spring Security 폼 로그인, BCrypt, 계정은 환경변수, 출처를 보관해도 글은 유지한다고 정했다. 공개 화면 ADR(`3-public-reader.md`)의 Thymeleaf 화면과 CSS를 같이 쓴다.

완료 기준: 블로그 URL로 출처 등록 → 수집 → 태그 부여까지 동작한다.

## Decision and reasons

| Decision | Reason |
|---|---|
| PR 4개를 공개 화면 스택 위에 쌓음: 로그인 → 출처 관리 → 태그 규칙 → RSS 자동 탐색(완료 기준 통합 테스트) | 공통 레이아웃·Thymeleaf·보안 설정 충돌을 피함. 아래 PR이 위 PR의 기반 |
| `/admin`, `/admin/**`는 `ROLE_ADMIN`, 로그인 화면 `/admin/login`과 나머지 공개 경로는 모두 허용 | 공개 읽기는 로그인 없이(MVP). 관리 경로만 막음 |
| 계정은 환경변수 `JBOARD_ADMIN_USERNAME`, `JBOARD_ADMIN_PASSWORD_HASH`(BCrypt 해시)로 받아 `InMemoryUserDetailsManager` 하나로 둠. 둘 중 하나가 없거나 해시가 BCrypt 형식(`$2a`/`$2b`/`$2y`, 비용 04~31)이 아니면 앱이 시작하지 않음 | 평문 비밀번호가 환경변수·프로세스 정보에 남지 않음. 설정 누락을 배포 때 바로 알아챔(조용히 로그인이 안 되는 상태를 만들지 않음) |
| CSRF 보호는 기본값 그대로. 로그아웃은 POST `/admin/logout` | 관리 작업은 모두 POST 폼. 공개 검색 폼은 GET이라 토큰이 붙지 않음(테스트로 확인) |
| 테스트 계정은 `src/test/resources/config/application.properties`(테스트 전용 비밀번호의 해시) | 운영 설정 파일을 건드리지 않고 모든 통합 테스트가 같은 계정을 씀 |
| `compose.yaml`의 앱 환경변수에 두 값을 넘기고 `.env.example`에 자리를 둠. 해시 만드는 방법은 README(`htpasswd` 대화형 입력) | 해시에 `$`가 있어 `.env`에서는 작은따옴표로 감싸야 함. 비밀번호를 명령행 인자로 넘기면 셸 기록에 남음 (Codex 리뷰 1회차 지적). 환경변수 이름에서 속성으로 바인딩되고 `$`가 그대로 남는 것은 `AdminPropertiesTests`가 확인 |

## Follow-up (2026-12-26, 출처 관리)

| Decision | Reason |
|---|---|
| `source.lifecycle`(`ACTIVE`, `PAUSED`, `ARCHIVED`) 열을 V3로 추가. 기존 행은 `ACTIVE` | 관리자가 정하는 수집 여부를 한 값으로 둠. 출처 상태 판단(#5)의 정상·불안정·끊김·휴면·주소 이전은 수집 기록에서 계산하는 별개의 값이고, #5의 "일시정지"는 이 열에서 읽음. #5의 기준값은 다루지 않음 |
| 전이는 `SourceLifecycle` 한 곳에: 일시정지는 수집 중에서만, 재개는 일시정지·보관에서, 보관은 보관이 아닐 때. 허용되지 않는 전이는 409 | 화면은 가능한 버튼만 그리지만, 오래된 화면에서 보낸 요청도 상태를 깨지 않게 |
| 스케줄러는 `ACTIVE`만 고르고, 각 수집 직전에 `lifecycle`과 `next_fetch_at`을 다시 읽어 확인(`FeedCollector.collectIfDue`). 재개는 `next_fetch_at`을 건드리지 않음 | 동시 수집 8개 제한으로 기다리는 사이 일시정지·보관한 출처에도 요청이 나가지 않음. 일시정지 동안 시각이 지났으면 다음 스케줄에서 바로 수집하고, 실패 대기 중이면 대기를 지킴(R-05, Codex 리뷰 1회차) |
| 보관은 출처 행과 글을 지우지 않음. 공개 목록에 보관한 출처의 글이 그대로 보임 | MVP 방향 ADR(오래된 글까지 검색되는 것이 서비스 가치) |
| "지금 수집"은 요청 처리 중에 `FeedCollector.collect`를 그대로 부름(최대 15초). 수집 중·일시정지 출처에서 가능, 보관 출처는 409. 실패 뒤 대기 중(`consecutive_failures > 0`이고 `next_fetch_at`이 미래)이면 요청하지 않고 대기 시각을 알림. 결과는 새 글 수(전후 글 수 차이)나 `last_error` | 새 HTTP 경로를 만들지 않고 수집기의 SSRF 방지(R-01)와 백오프 기록을 그대로 씀. 수동 수집이 `Retry-After`와 지수 백오프를 건너뛰지 않음(R-05). 성공 뒤 일반 주기 안에서는 조건부 요청이라 허용 |
| 피드 주소를 바꾸면 ETag·Last-Modified를 지우고 `next_fetch_at`을 지금으로 | 검증자는 이전 주소의 응답에 묶인 값(R-05의 "받은 헤더만 전송") |
| 카테고리는 이름으로 찾고 없으면 만듦. 입력은 기존 이름을 `datalist`로 제안 | 카테고리 관리 화면 없이 등록 흐름 안에서 처리. `category.name` 정렬 규칙(`ai_ci`)이라 대소문자만 다른 이름은 같은 카테고리 |
| 입력 검사: 이름 1~200자, 사이트·피드 주소는 호스트가 있는 http·https 전체 주소(사용자 정보 불가, 피드 768자·사이트 2,048자), 카테고리 1~100자, 이미 등록된 피드 주소는 거부. 오류는 필드 옆에 `aria-invalid`·`aria-describedby`로 | 컬럼 길이와 유니크 키에서 나는 저장 실패를 화면 오류로 바꿈. 수집기의 주소 규칙과 같은 기준 |
| 목록은 `JdbcClient` 읽기 모델(출처별 글 수 포함). 쓰기는 엔티티 메서드 | 공개 화면과 같은 방식. 목록에 지연 로딩이 섞이지 않음 |

수집 결과(검증자, 다음 수집 시각, 실패 횟수) 기록과 관리자의 출처 변경은 같은 행을 `SELECT ... FOR UPDATE`(`PESSIMISTIC_WRITE`)로 잠그고 고쳐 서로 덮어쓰지 않는다. 수집기는 기록할 때 수집을 시작한 피드 주소와 현재 주소를 대조해, 수집 중에 주소가 바뀌었으면 이전 주소의 성공·304·실패 결과를 버리고, "지금 수집"은 결과를 반영하지 않았다고 알린다(이미 저장한 글은 남음). 네트워크 요청 동안에는 잠그지 않는다.

한 출처의 수집은 한 번에 하나만 돈다. `FeedCollector`가 진행 중인 출처 ID를 메모리에 두고, 이미 수집 중이면 스케줄러는 건너뛰고 "지금 수집"은 "이미 수집하고 있습니다"를 알린다. 겹친 두 요청 중 늦게 끝난 성공이 먼저 기록된 429의 `Retry-After` 대기를 지우는 일을 막는다(R-05, Codex 리뷰 2회차). 진행 여부 확인 뒤 최신 행을 다시 읽어 실패 대기·수집 시각을 판단한다. 앱이 인스턴스 하나(라즈베리파이)라는 전제이고, 여러 인스턴스로 늘리면 DB 수준의 점유가 필요하다.

등록·수정이 동시에 들어와 피드 주소나 새 카테고리 이름의 유니크 제약에 걸리면 한 번 다시 시도한다(`UniqueConflicts`: 원인 사슬에 Hibernate `ConstraintViolationException`의 `UNIQUE`가 있을 때만. `IDENTITY` 키라 `persist`에서 바로 INSERT되어 Spring 예외로 바뀌지 않은 채 올라옴. 다른 무결성 오류는 그대로 전파). 다시 시도할 때는 커밋된 행이 보여 피드 중복은 필드 오류가 되고 카테고리는 기존 행을 쓴다.

## Follow-up (2026-12-26, 태그 규칙 관리)

| Decision | Reason |
|---|---|
| `/admin/tag-rules`에서 규칙(제목 키워드 → 태그)을 추가·삭제. 태그는 이름으로 찾고 없으면 만듦 | 규칙 하나를 바꾸는 단위가 작아 수정 화면 없이 삭제 후 추가로 충분함 |
| 같은 태그에 대소문자만 다른 키워드는 중복으로 거부 | 수집기 ADR: `tag_rule.keyword`는 `as_ci` 유니크. 제목 매칭도 대소문자만 무시 |
| 동시 추가로 유니크 제약(태그 이름, 키워드·태그)에 걸리면 `UniqueConflicts`로 한 번 다시 시도 | 출처 등록과 같은 방식. 다시 시도하면 커밋된 행이 보여 중복 오류나 기존 태그 사용이 됨 |
| 규칙은 다음 수집부터 적용. 규칙을 지워도 이미 붙은 태그와 태그 자체는 남음 | 수집기는 수집할 때마다 규칙을 읽음(수집기 ADR). 기존 글에 다시 적용하는 기능은 이번에 넣지 않음. 완료 기준(등록 → 수집 → 태그)은 새 수집으로 충족됨 |

## Follow-up (2026-12-26, RSS 자동 탐색)

| Decision | Reason |
|---|---|
| 등록 화면의 "블로그 주소로 피드 찾기"가 `FeedDiscovery`를 부르고, 찾은 첫 피드를 피드 주소 칸에, 블로그 주소를 사이트 주소 칸에 채움. 나머지 후보는 `datalist`로 제안. 저장은 관리자가 확인한 뒤 기존 등록 폼으로 | 자동 탐색은 입력 보조일 뿐 등록 규칙(검사·중복 거부)은 하나로 유지 |
| 페이지와 후보 피드를 모두 수집기의 `FeedFetcher`로 가져옴. `Fetched`에 마지막 응답 주소(`uri`)를 더함 | 새 HTTP 경로 없이 SSRF 방지(R-01: 공개 주소만, 리다이렉트마다 재검사, 5회·크기·시간 제한)를 그대로 씀. 상대 `href`는 리다이렉트 뒤의 실제 페이지 주소 기준으로 풀어야 함 |
| 입력 주소 자체가 RSS·Atom으로 파싱되면 그 주소를 후보로. 아니면 HTML의 `<link rel="alternate" type="application/(rss|atom|rdf)+xml" href>`를 찾아 앞에서 3개까지 가져와 파싱되는 것만 후보로 | 피드 주소를 바로 넣는 경우도 같은 흐름으로 처리. 후보 확인 요청 수를 묶어 한 번의 탐색이 내는 요청을 최대 4개로 제한 |
| `<link>` 추출은 정규식(`FeedLinks`). 새 HTML 파서 의존성을 넣지 않음 | 필요한 것은 `<link>` 태그 속성뿐. `href`는 http·https와 호스트가 있는 주소만 남김 |
| 탐색 실패는 이유(가져오기 실패 사유 또는 링크 없음)를 `role="alert"`로 보여 주고 입력한 주소를 유지 | 관리자가 피드 주소를 직접 입력해 이어 갈 수 있게 |

완료 기준(로그인 → 블로그 주소 → 피드 탐색 → 등록 → 지금 수집 → 태그 규칙 적용 → 공개 화면의 태그)은 `FeedDiscoveryAdminTests`가 한 흐름으로 검사한다. 운영 주소 정책(공개 주소만)으로 루프백·사설·메타데이터 주소와 `file:`을 거부하는 것은 `FeedDiscoveryAddressPolicyTests`가 확인한다.

## Rejected alternatives

- **평문 비밀번호 환경변수를 시작할 때 해시**: 평문이 환경과 프로세스 정보에 남음. MVP 방향 ADR의 BCrypt 결정과도 어긋남.
- **DB 사용자 테이블**: 관리자 1명이라 가입·변경 화면이 필요 없음.
- **HTTP Basic**: 로그아웃이 없고 브라우저가 자격 증명을 계속 보냄.

## Cautions when touching this

- 로그인 시도 횟수 제한이 없다. 공개 주소에 노출되기 전에 Cloudflare 쪽 제한이나 앱의 잠금 정책을 정한다.
- Cloudflare Tunnel 뒤에서는 앱이 http로 요청을 받는다. 세션 쿠키 `Secure`와 전달 헤더 처리는 배포(#7)에서 정한다.
