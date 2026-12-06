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

## Follow-up (2026-12-07, PR #24 피드 가져오기)

| Decision | Reason |
|---|---|
| 가져오기 결과는 `FetchResult` sealed 타입(`Fetched`, `NotModified`, `Failed`)으로 돌려줌. 실패는 예외가 아니라 값이고 `Failed`는 사유 문자열과 `Retry-After`를 가짐 | 실패는 수집의 정상 결과. 스케줄러는 세 경우를 `switch`로 빠짐없이 처리하고, 사유는 `last_error`에 그대로 남김 |
| 성공은 200만. 그 밖의 2xx와 3xx(리다이렉트 제외), 4xx, 5xx는 실패. `Retry-After`는 429·503에서만 읽고 초 단위와 HTTP 날짜를 모두 받음 | 설계의 "429·503의 Retry-After는 따른다" |
| 차단 대상: `InetAddress`의 any-local, 루프백, 링크 로컬, 사설(site-local), 멀티캐스트에 더해 IPv6 ULA(`fc00::/7`)와 공유 주소 공간(`100.64.0.0/10`) | JDK의 site-local은 IPv4 사설 대역과 폐기된 `fec0::/10`만 잡음. `100.64.0.0/10`은 통신사 NAT와 Tailscale 같은 사설 망이 씀 |
| 호스트가 여러 IP로 풀리면 하나라도 차단 대상이면 요청하지 않음 | 일부만 공개 주소인 이름으로 내부망에 닿는 것을 막음 |
| 크기 상한은 JDK 25의 `BodyHandlers.limiting`, 전체 시간 상한은 리다이렉트를 포함한 요청 전체의 마감 시각을 두고 `sendAsync` 결과를 남은 시간만큼만 기다린 뒤 취소 | `HttpRequest.timeout`은 응답 헤더까지만 재므로 본문을 천천히 보내는 서버를 막지 못함 |
| 상한값(연결 5초, 전체 15초, 5MB, 리다이렉트 5회)은 `FetchLimits` 하나에 모으고, 테스트만 작은 값을 넣음 | 15초를 실제로 기다리지 않고 시간·크기 상한을 테스트하기 위해. 운영 코드는 기본값 생성자만 씀 |
| 리다이렉트를 따라가도 출처의 `feed_url`은 바꾸지 않음 | 주소 이전 판단은 출처 상태(#5)의 일 |
| 이름 해석도 전체 시간 상한에 넣음. 해석은 가상 스레드에서 돌리고 남은 시간만 기다림. 요청을 보내기 전에 남은 시간이 없으면 보내지 않음 | 느린 DNS로 15초를 넘기지 않게 (Codex 리뷰 1회차 지적) |
| 쿼리만 있는 `Location`(`?page=2`)은 현재 경로에 쿼리만 바꿔 붙임 | JDK `URI.resolve`는 RFC 2396 방식이라 마지막 경로 조각을 지움. RFC 3986과 다름 (Codex 리뷰 1회차 지적) |
| 사용자 정보(`user:pass@`)가 든 URL은 요청하지 않음 | 자격 증명을 피드 요청에 싣지 않고 `last_error`에도 남기지 않음 (Codex 리뷰 1회차 지적) |
| 304에 실린 ETag·Last-Modified도 결과에 담음. 저장은 받은 값만 바꾸고 안 온 값은 둠(스케줄러 PR) | RFC 9111 4.3.4: 304는 저장된 응답의 검증자를 갱신할 수 있음 (Codex 리뷰 1회차 지적) |
| 프록시를 쓰지 않음(`NO_PROXY`) | 프록시를 거치면 주소 검사가 실제 목적지가 아니라 프록시에 대해 이뤄짐 |
| 실패 사유에는 URL 대신 호스트와 예외 종류·메시지만 넣음 | 쿼리에 든 토큰이 `last_error`에 남지 않게 (Codex 리뷰 2회차 지적) |
| 검증자는 출처 단위로 하나만 두고, 리다이렉트 목적지가 바뀌어도 같은 값을 보냄 | 검증자를 응답 URI에 묶으려면 컬럼이 더 필요함. 목적지가 바뀌었는데 ETag가 우연히 같을 가능성은 낮음. 필요하면 출처 상태(#5)에서 주소 이전과 함께 다룸 |

남은 위험(DNS 리바인딩): 주소 검사와 `HttpClient`의 연결은 각자 이름을 해석한다. JDK 25 `HttpClient`는 프록시가 없으면 `new InetSocketAddress(host, port)`로, 즉 `InetAddress.getByName`으로 해석하므로(JDK 소스 `HttpRequestImpl.getAddress`) 주소 검사가 채운 JVM DNS 캐시(`networkaddress.cache.ttl`, 기본 30초)를 그대로 쓴다. 검사 직후 캐시가 만료되는 순간에만 다른 주소로 연결될 수 있다. 운영에서 `networkaddress.cache.ttl`을 0으로 두지 않는다. 연결 주소를 요청마다 고정하려면 `HttpClient` 대신 다른 HTTP 클라이언트나 검사 프록시가 필요하고, 이는 설계(JDK `HttpClient`)를 바꾸는 결정이라 관리자에게 넘긴다.
## Follow-up (2026-12-07, PR #25 피드 파싱과 중복 없는 저장)

| Decision | Reason |
|---|---|
| link는 피드 URL 기준으로 절대 주소로 바꾸고 http·https만 받음. guid가 없으면 바꾼 link를 guid로 씀. link가 없거나 웹 주소가 아니거나 guid·link가 2,048자를 넘는 글은 저장하지 않음 | `item.guid`·`link`는 NOT NULL이고 중복 판정의 기준. 상대 링크를 그대로 두면 다른 출처의 같은 경로가 전역 `link_hash`에서 충돌함 (Codex 리뷰 1회차 지적). 리다이렉트 뒤의 최종 주소가 아니라 등록된 피드 URL을 기준으로 함. 쿼리만 있는 상대 링크는 가져오기의 `Location` 처리와 같은 `RelativeUri`로 RFC 3986대로 해석 (Codex 리뷰 2회차 지적) |
| 제목·요약은 HTML을 걷어낸 평문으로 500자, 작성자는 255자에서 자름. 제목이 비면 link를 제목으로 씀 | 컬럼 길이에 맞춰 저장 실패를 막음. 글 목록에 빈 제목을 두지 않음 |
| HTML 제거는 jsoup 없이 `PlainText`로: 입력을 한 번만 앞으로 읽는 스캐너. 따옴표 안의 `>`를 인식하고, script·style 내용과 주석을 버리고, 블록 태그는 공백, 인라인 태그는 빈 문자열, 기본 엔티티와 숫자 엔티티를 해제. 결과가 상한 길이에 닿으면 멈춤 | 설계에 없는 의존성을 늘리지 않음. 처음 쓴 정규식은 닫히지 않은 태그에서 같은 구간을 반복 검사해 최대 5MB 입력의 CPU 시간을 제한하지 못함 (Codex 리뷰 1회차 지적). 출력은 `th:text`로 이스케이프되므로(R-02) 요약은 미리보기 용도면 충분함 |
| 제목은 피드가 HTML이라고 밝힌 경우에만, 요약은 Atom이 `type="text"`라고 밝힌 경우를 빼고 마크업 제거와 엔티티 해제를 함. 평문은 공백과 길이만 정리 | RSS 제목은 평문이라 `List<String>` 같은 제목이 지워지면 안 됨. 평문에 문자 그대로 쓴 `&amp;`도 그대로 둠 (Codex 리뷰 2회차 지적). RSS 설명은 관례상 HTML |
| Rome의 `setAllowDoctypes(false)`로 DOCTYPE이 있는 문서는 통째로 거부 | 외부 엔티티(XXE)와 엔티티 확장 공격을 DOCTYPE 단계에서 막음. RSS·Atom에는 DOCTYPE이 필요 없음 |
| 저장은 출처별 guid 해시와 전체 link 해시를 한 번씩 조회한 뒤 글 순서대로, 저장에 성공한 글의 해시만 이후 판정에 더함. 글마다 `REQUIRES_NEW` 트랜잭션으로 저장하고 유니크 위반(`ConstraintKind.UNIQUE`)만 건너뛰며 다른 제약 위반은 그대로 던짐 | 한 트랜잭션에서 제약 위반이 나면 나머지 글까지 롤백됨. 호출자가 트랜잭션을 열었어도 그 트랜잭션을 롤백 전용으로 만들지 않음. 먼저 피드 안 중복을 지우면 DB 중복으로 건너뛸 글이 저장할 수 있었던 글을 가림 (Codex 리뷰 1회차 지적). 출처 삭제 같은 외래 키 위반을 조용히 삼키지 않음 |
| 파서 테스트 샘플은 실제 피드(GitHub releases Atom, AWS Architecture Blog RSS 2.0, Debian News RSS 1.0)를 받아 글 2개로 줄인 것 | 설계의 "실제 피드 샘플로 만든 파서 테스트" |

## Follow-up (2026-12-07, PR #26 스케줄러, 백오프, 태그 규칙)

| Decision | Reason |
|---|---|
| 실패 뒤 대기는 `30분 × 2^n`이고 n은 이번 실패를 더한 연속 실패 횟수(첫 실패 60분, 둘째 120분, … 최대 24시간) | 설계 문구 "30분 × 2^연속실패"를 그대로 따름. 성공 주기(30분)보다 첫 실패 대기가 길어 실패한 서버를 바로 다시 두드리지 않음 |
| `Retry-After`가 백오프보다 길면 `Retry-After`를(24시간보다 길어도), 짧으면 백오프를 씀. `DATETIME(6)`에 저장할 수 없는 시각(9999-12-31T23:59:59Z 이후)만 그 시각으로 자름 | 서버가 요청한 대기보다 먼저 부르지 않고(R-05), 짧은 값으로 백오프를 줄이지도 않음. 24시간 상한은 계산한 지수 백오프에만 둠 (Codex 리뷰 2·3회차 지적). 저장할 수 없는 값은 상태 저장이 실패하고 그 실패가 짧은 백오프로 다시 기록됨 (Codex 리뷰 1회차 지적) |
| 한 번의 실행은 지난 출처를 모두 수집하고 끝날 때까지 기다린 뒤 끝남. `fixedDelay` 1분이라 실행이 겹치지 않음 | 같은 출처를 두 실행이 동시에 수집하지 않음. 동시 수집 8개는 가상 스레드 + `Semaphore`. 1분은 실행 사이 간격이라, 출처 77개가 한꺼번에 만료되고 모두 15초를 쓰면 다음 조회는 약 3분 30초 뒤(8개씩 10번 × 15초 + 1분). 30분 주기에 비해 작은 지연이라 받아들임 |
| 수집은 앱 인스턴스 하나에서만 돈다고 가정함. 출처를 DB에서 선점하지 않음 | 운영은 단일 서버(MVP 방향 ADR). 인스턴스를 늘리기 전에 `next_fetch_at` 선점 갱신이나 단일 실행 잠금을 넣어야 같은 출처를 두 번 부르지 않음 (Codex 리뷰 1회차 지적) |
| 수집 중 예상하지 못한 예외(파싱 실패, 잘못된 피드 URL 포함)도 실패로 기록하고 백오프함. `last_error`에는 `invalid feed url`, `unparsable feed: <파서 메시지>`, `collect error: <예외 종류>`처럼 URL 없는 요약만 남기고 전체 예외는 로그로 | 매번 같은 예외가 나는 출처를 1분마다 다시 부르지 않음 (R-05). 예외 메시지에 든 URL의 쿼리 토큰을 DB에 남기지 않음 (Codex 리뷰 1회차 지적) |
| 200 응답이면 받은 ETag·Last-Modified로 둘 다 바꾸고(안 온 헤더는 지움), 304면 실려 온 헤더만 바꾸고 안 온 헤더는 둠. 컬럼 길이(512자, 64자)를 넘는 헤더는 저장하지 않음 | "받은 헤더만 저장·전송". 200은 새 표현이라 예전 검증자가 남으면 안 되고, 304는 RFC 9111 4.3.4대로 실린 검증자만 갱신. 너무 긴 헤더로 출처 갱신이 실패하지 않게 |
| 태그는 글을 저장하는 트랜잭션 안에서 붙임. 규칙은 수집할 때마다 읽고, 키워드는 `Locale.ROOT` 소문자로 바꿔 제목에 포함되는지 봄 | 관리자가 바꾼 규칙이 다음 수집부터 바로 적용됨 |
| 자동 수집은 `jboard.collector.scheduling-enabled=true`일 때만 켜짐(기본 꺼짐). 통합 테스트는 `collectDue()`를 직접 부름 | 실제 연결 주소를 주소 규칙에 묶지 못하는 잔여 위험(PR #24 "남은 위험")을 관리자가 정하기 전에 배포만으로 외부 요청이 나가지 않게 (Codex 리뷰 2회차 지적). 운영에서는 환경변수 `JBOARD_COLLECTOR_SCHEDULING_ENABLED=true`로 켬 |
| 운영 `AddressPolicy`는 `publicOnly` 빈. 통합 테스트만 `@Primary` 빈으로 루프백을 허용 | 설계의 "테스트에서만 루프백 허용" |
