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
| 로그아웃에 성공하면 공개 홈(`/`)으로 감. 로그인 화면에 `?logout` 안내를 두지 않음 | 성공 경로에서 쓰이지 않는 안내였고, 로그인한 관리자가 `/admin/login?logout`을 열어도 "로그아웃했습니다"가 보였음 (리뷰 지적) |
| 통합 테스트의 폼 제출 도우미(`AdminSession.submit`)는 화면의 폼을 읽어 그 `action`으로 hidden 값과 함께 POST하고, 폼의 `method`가 `post`(대소문자 무시)가 아니면 보내기 전에 실패 | 도우미가 늘 POST를 보내 폼에서 `method`가 빠진 회귀를 폼 자체의 문제로 짚지 못함 (리뷰 지적). 지금은 `method`가 빠지면 Thymeleaf가 CSRF 토큰을 넣지 않아 403으로 간접적으로만 드러남 |
| 테스트 계정은 `src/test/resources/config/application.properties`(테스트 전용 비밀번호의 해시) | 운영 설정 파일을 건드리지 않고 모든 통합 테스트가 같은 계정을 씀 |
| `compose.yaml`의 앱 환경변수에 두 값을 넘기고 `.env.example`에 자리를 둠. 해시 만드는 방법은 README(`htpasswd` 대화형 입력) | 해시에 `$`가 있어 `.env`에서는 작은따옴표로 감싸야 함. 비밀번호를 명령행 인자로 넘기면 셸 기록에 남음 (Codex 리뷰 1회차 지적). 환경변수 이름에서 속성으로 바인딩되고 `$`가 그대로 남는 것은 `AdminPropertiesTests`가 확인 |

## Rejected alternatives

- **평문 비밀번호 환경변수를 시작할 때 해시**: 평문이 환경과 프로세스 정보에 남음. MVP 방향 ADR의 BCrypt 결정과도 어긋남.
- **DB 사용자 테이블**: 관리자 1명이라 가입·변경 화면이 필요 없음.
- **HTTP Basic**: 로그아웃이 없고 브라우저가 자격 증명을 계속 보냄.

## Cautions when touching this

- 로그인 시도 횟수 제한이 없다. 공개 주소에 노출되기 전에 Cloudflare 쪽 제한이나 앱의 잠금 정책을 정한다.
- Cloudflare Tunnel 뒤에서는 앱이 http로 요청을 받는다. 세션 쿠키 `Secure`와 전달 헤더 처리는 배포(#7)에서 정한다.
