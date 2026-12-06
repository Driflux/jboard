---
issue: 2
area: collector
summary: 출처·글·태그 스키마, RSS/Atom 피드 가져오기·파싱·중복 없는 저장, 스케줄과 백오프의 설계
status: confirmed
date: 2026-12-07
paths:
  - src/main/resources/db/migration/**
  - src/main/java/io/github/driflux/jboard/**
related:
  - docs/adr/20261205-mvp-direction-stack.md
---

# 출처·글·태그 스키마와 RSS 수집기

## Background

등록된 RSS/Atom 출처를 주기적으로 수집해 중복 없이 저장한다. MVP 방향 ADR(`20261205-mvp-direction-stack.md`)에서 수집은 RSS/Atom만, 피드당 30분 주기, ETag·If-Modified-Since 조건부 요청과 guid/링크 유니크 키, `@Scheduled` + 가상 스레드, AI 없는 분류(피드 단위 카테고리 + 제목 키워드→태그)를 정했다. 이 ADR은 이슈 #2 "설계 (2026-12-07 확정)" 절을 옮기고, 구현 중 정한 내용을 Follow-up으로 덧붙인다.

완료 기준: 테스트 피드 수집 후 재요청 시 304 처리, 중복 저장 0건.

## Decision and reasons

| Decision | Reason |
|---|---|
| PR 4개를 `gh stack`으로 쌓음: 스키마와 JPA 엔티티 → 피드 가져오기(HTTP, SSRF 방지, 조건부 요청) → 피드 파싱과 중복 없는 저장 → 스케줄러, 백오프, 태그 규칙 | 리뷰하기 좋은 크기, 아래 PR이 위 PR의 기반 |
| 데이터 접근은 JPA + QueryDSL. QueryDSL은 관리가 이어지는 OpenFeign 포크(`io.github.openfeign.querydsl`, 7.x) | 원래 QueryDSL(`com.querydsl`)은 관리가 멈춤. Spring Boot 4.2·Hibernate 7 호환은 첫 PR 빌드로 확인하고, 안 되면 다시 결정 |
| 중복 방지: 저장 전에 해시로 이미 있는 글을 조회해 거르고, DB 유니크 키를 마지막 방어선으로 둠. 동시 저장으로 유니크 키 위반이 나면 그 글만 건너뜀 | 헤더를 지원하지 않는 서버도 있어 조건부 요청만으로는 중복을 막지 못함 |
| 스키마: `category(id, name)`, `source(id, type, name, site_url, feed_url 유니크, category_id, etag, last_modified, next_fetch_at, consecutive_failures, last_success_at, last_error, created_at, updated_at)`, `item(id, source_id, guid, guid_hash, link, link_hash, title, summary, author, published_at, collected_at)`, `tag(id, name 유니크)`, `item_tag(item_id, tag_id)`, `tag_rule(id, keyword, tag_id)` | 출처 `type`은 RSS로 시작해 다른 수집 방식을 붙일 자리를 둠 |
| `item` 유니크: `(source_id, guid_hash)`, `link_hash`. 해시는 SHA-256 | 긴 URL의 인덱스 길이 제한 회피 |
| `summary`: 피드 설명에서 HTML을 걷어낸 평문 최대 500자 | 목록 화면 표시용 |
| FULLTEXT 인덱스는 #3, 출처 상태 컬럼과 기준값은 #5 | 이 이슈는 수집과 저장만 다룸. 출처 상태 기준값은 관리자 설정(CLAUDE.md) |
| 피드 파서는 Rome(`com.rometools:rome`)으로 RSS 0.9x/1.0/2.0, Atom을 공통 객체로 받고, 파서 어댑터 클래스 하나 뒤에 감춤 | Rome을 쓰기 어려워지면 그 클래스만 StAX 직접 구현으로 바꿈. 실제 피드 샘플로 만든 파서 테스트는 구현과 무관하게 유지 |
| 파서는 DTD와 외부 엔티티(XXE)를 끄고 테스트로 확인 | 외부 입력 XML |
| HTTP는 JDK `HttpClient`. 자동 리다이렉트를 끄고 최대 5회 직접 따라가며, 매번 DNS로 IP를 확인해 사설·루프백·링크 로컬·멀티캐스트를 차단 | SSRF 방지 (REVIEW.md R-01) |
| http, https만 허용. 연결 5초, 전체 15초 타임아웃. 응답 5MB 초과 시 중단. User-Agent `jboard-feed-fetcher/0.1` | 응답 크기와 시간 상한 (R-01) |
| 주소 허용 규칙은 주입 가능하게 두고, 테스트에서만 루프백을 허용 | WireMock 테스트 서버가 루프백에서 뜸 |
| 조건부 요청은 받은 헤더만 저장·전송 | GitHub releases 피드는 ETag만 주고 Last-Modified가 없음 |
| `@Scheduled`가 1분마다 `next_fetch_at`이 지난 출처를 골라 출처마다 가상 스레드로 수집. 동시 수집 최대 8개 | 피드별 작업이 작고 독립적 |
| 성공(304 포함)은 30분 뒤, 실패는 30분 × 2^연속실패(최대 24시간). 429·503의 `Retry-After`는 따름 | 상대 서버를 과도하게 호출하지 않음 (R-05) |
| 30분 주기와 24시간 상한은 `application.properties` | 출처 상태 기준값(관리자 설정)은 #5 |
| 글 저장 시 제목에 키워드가 있으면(대소문자 무시) 태그를 붙임 | 규칙 변경을 기존 글에 다시 적용하는 기능은 #4에서 필요하면 추가 |
| 테스트는 WireMock(테스트 피드 서버)과 Testcontainers MySQL. 완료 기준을 통합 테스트로 확인 | 실제 HTTP와 실제 DB 제약으로 검증 |
| PR마다 PR 전 Codex 리뷰(CLAUDE.md 규칙). Gradle 의존성·마이그레이션 변경은 HIGH라 관리자 `reviewed`가 필요 | 저장소 리뷰 파이프라인 규칙 |

## Rejected alternatives

- **원래 QueryDSL(`com.querydsl` 5.x)**: 관리가 멈춰 Hibernate 7·Jakarta Persistence 최신 버전을 따라가지 않음.
- **긴 URL에 직접 유니크 인덱스**: InnoDB 인덱스 키 길이 제한에 걸림. SHA-256 해시 컬럼으로 대신함.
- **StAX 직접 파서**: 지금은 Rome으로 충분. Rome을 쓰기 어려워지면 어댑터 뒤에서 교체.
- **Spring Batch**: 수집 작업에는 과함 (MVP 방향 ADR).

## Cautions when touching this

- `src/main/resources/db/migration/**`의 적용된 마이그레이션은 고치지 않고 새 파일을 추가한다 (R-04).
- 조건부 요청 헤더는 서버가 준 값만 그대로 돌려보낸다. 받지 않은 헤더를 만들어 보내지 않는다.
- 유니크 키 위반은 동시 저장에서 나는 정상 경로다. 그 글만 건너뛰고 나머지 저장을 계속한다.

## Follow-up (2026-12-07, PR #23 스키마와 JPA 엔티티)

| Decision | Reason |
|---|---|
| QueryDSL OpenFeign 포크 7.8(`querydsl-jpa`, `querydsl-apt:jpa`)이 Spring Boot 4.2.0·Hibernate 7에서 Q 클래스 생성과 쿼리 실행까지 동작함을 확인 | 설계의 "첫 PR 빌드로 확인" 조건. 7.8.2는 `querydsl-apt`가 Maven Central에 없어 두 모듈이 모두 있는 7.8로 맞춤 |
| `guid_hash`, `link_hash`는 소문자 16진수 `CHAR(64)` | MySQL `SHA2(값, 256)`과 같은 형식이라 운영 중 SQL로 바로 조회·검증할 수 있음. `BINARY(32)`보다 인덱스가 크지만 이 규모에서는 문제되지 않음 |
| `feed_url`은 `VARCHAR(768)`에 직접 유니크, 정렬 규칙은 `utf8mb4_0900_bin` | utf8mb4에서 인덱스 키 상한(3,072바이트)에 맞는 최대 길이. 피드 주소는 글 링크보다 짧고, 출처 등록 화면에서 사람이 읽는 값이라 해시를 두지 않음. 기본 정렬 규칙(`utf8mb4_0900_ai_ci`)은 경로 대소문자만 다른 주소를 같은 값으로 보지만 URL 경로는 대소문자를 구분함 (Codex 리뷰 1회차 지적) |
| `etag`, `last_modified`는 서버가 보낸 헤더 문자열을 그대로 저장 | 받은 값을 바꾸지 않고 돌려보내야 조건부 요청이 맞음. 날짜로 파싱했다가 다시 쓰면 서버의 형식과 달라질 수 있음 |
| `category.name`, `tag_rule(keyword, tag_id)`에도 유니크. `tag_rule.keyword`의 정렬 규칙은 `utf8mb4_0900_as_ci` | 같은 이름의 카테고리, 같은 규칙이 두 번 있으면 의미가 없음. 제목 매칭은 대소문자만 무시하므로 유니크 비교도 대소문자만 무시하고 악센트는 구별함 (Codex 리뷰 1회차 지적) |
| `spring.jpa.hibernate.ddl-auto=validate` | 스키마는 Flyway가 만들고, Hibernate는 엔티티가 스키마와 맞는지 시작할 때 확인 |
| 시각은 `Instant` ↔ `DATETIME(6)`, `hibernate.jdbc.time_zone=UTC` | 서버 시간대와 무관하게 UTC로 저장 |
| `spring-boot-starter-jdbc`는 남김 | `spring-boot-starter-data-jpa`가 의존성으로 함께 가져오므로 빼도 동작은 같음. 최소 변경을 택함 |
