---
issue: 3
area: reader
summary: 공개 화면의 글 목록 조회, 커서 페이지네이션, MySQL FULLTEXT ngram 한글 검색, 3단 리더 화면의 설계
status: confirmed
date: 2026-12-26
paths:
  - src/main/java/io/github/driflux/jboard/reader/**
  - src/main/resources/templates/**
  - src/main/resources/static/**
  - src/main/resources/db/migration/V2__add_item_listing_and_fulltext.sql
related:
  - docs/adr/20261205-mvp-direction-stack.md
  - docs/adr/2-rss-collector.md
---

# 공개 화면: 3단 리더, 커서 페이지네이션, 한글 검색

## Background

방문자가 로그인 없이 글을 탐색하고 검색한다(이슈 #3). MVP 방향 ADR에서 Thymeleaf 서버 렌더링, 3단 리더, 라이트 기본 + 시스템 다크, WCAG 2.2 AA, 커서 기반 "더 보기"(무한 스크롤 금지), MySQL FULLTEXT ngram, 좁은 화면에서는 원문 링크를 정했다. 수집기 ADR(`2-rss-collector.md`)은 FULLTEXT 인덱스를 이 이슈로 넘겼다.

완료 기준: 한글 검색 결과가 나온다. 키보드만으로 검색, 필터, 더 보기, 미리보기를 조작할 수 있다.

## Decision and reasons

| Decision | Reason |
|---|---|
| PR 3개를 `gh stack`으로 쌓음: 목록 조회와 한글 검색 → 서버 렌더링 3단 화면 → 자바스크립트 점진적 향상 | 아래 PR이 위 PR의 기반. 화면은 자바스크립트 없이 먼저 완성되고, 향상은 따로 리뷰함 |
| 목록 시각은 `item.listed_at` 저장 생성 열: `COALESCE(LEAST(published_at, collected_at), collected_at)`. 인덱스 `(listed_at, id)` | 게시 시각 순이 독자에게 맞지만 피드가 게시 시각을 빼거나 미래 시각을 적기도 함. 수집 시각보다 늦지 않게 자름. 식이 결정적이라 생성 열로 두고 인덱스로 커서 조회를 받음 |
| 정렬은 `listed_at DESC, id DESC`, 커서는 마지막 글의 `(listed_at, id)`. 토큰은 `<epoch 마이크로초>_<id>` | 같은 시각의 글이 있어도 빠짐·중복이 없음. `DATETIME(6)` 정밀도와 맞춤 |
| 검색 중에도 시간순 정렬과 같은 커서를 씀(관련도 정렬 없음) | 날짜별 시간순 목록이라는 화면 구조를 검색에서도 유지하고, 조회 모양을 하나로 둠 |
| FULLTEXT `(title, summary) WITH PARSER ngram`, `ngram_token_size`는 기본값 2 | MVP 방향 ADR. 한국어는 두 글자 단위로 부분 일치함 |
| 인덱스를 만들 때만 `innodb_ft_enable_stopword=OFF` | ngram 파서는 불용어를 "포함하는" 토큰을 버림. 기본 영어 불용어에 `a`, `i`가 있어 `AI` 같은 단어가 색인되지 않음(테스트로 확인). InnoDB는 인덱스를 만들 때의 불용어 설정을 인덱스에 기록함. 마이그레이션 끝에서 그 연결의 세션 값을 `DEFAULT`, 즉 이전 세션 값이 아닌 서버 전역 기본값으로 되돌림. Flyway는 애플리케이션과 같은 연결 풀에서 연결을 빌리지만 애플리케이션은 이 변수를 세션에서 바꾸지 않으므로, 풀로 돌아간 연결도 새 연결과 같은 값을 가짐(애플리케이션 연결에는 영향 없음) |
| 생성 열, 목록 인덱스, FULLTEXT 인덱스를 `ALTER TABLE` 하나로 추가 | MySQL 8의 InnoDB DDL은 문장 단위로 원자적이라 실패하면 셋 다 남지 않음. 문장을 나누면 앞 문장만 적용된 채 실패해 V2를 그대로 다시 실행할 수 없음 (Codex 리뷰 1회차 지적). 저장 생성 열 때문에 테이블을 복사해 재구성하고, 그동안 `item` 쓰기가 막힘. 글 수가 적은 지금 적용함 |
| 검색은 `BOOLEAN MODE`에서 단어마다 `+"단어"`(모든 단어를 구문으로 요구). 입력에서 불리언 연산자 문자(`+-<>()~*"@`)는 공백으로 바꿈 | 자연어 모드는 2글자 조각 하나만 맞아도 결과에 넣어 잡음이 많음. 사용자 입력이 연산자로 해석되지 않게 |
| 2글자 미만 단어는 버리고, 입력 100자, 단어 10개까지만 씀 | 토큰 크기보다 짧은 단어는 ngram 인덱스로 찾을 수 없음. 검색 비용 상한 |
| 공개 화면 조회는 `JdbcClient` SQL. 시각은 `LocalDateTime`(UTC)으로 주고받음 | `MATCH ... AGAINST`와 생성 열은 JPA 엔티티에 없음. 드라이버의 시간대 변환을 피하려고 UTC `LocalDateTime`을 직접 씀(엔티티는 `hibernate.jdbc.time_zone=UTC`) |
| 한 페이지 30개, 31개를 읽어 다음 페이지 여부를 판단 | 다음 페이지가 없을 때 "더 보기"를 그리지 않음 |

## Rejected alternatives

- **`COALESCE(published_at, collected_at)`를 쿼리에서 정렬**: 인덱스를 쓰지 못해 페이지마다 전체 정렬.
- **`collected_at` 순 정렬**: 첫 수집 때 모든 과거 글이 같은 날짜에 몰림.
- **오프셋 페이지네이션**: 새 글이 들어오면 다음 페이지에 중복이 생김. MVP 방향 ADR이 커서를 정함.
- **불용어 사용자 테이블**: 빈 표를 하나 더 관리해야 함. 인덱스 생성 때 끄는 것으로 충분함.
- **QueryDSL 템플릿이나 Hibernate 함수 등록으로 `MATCH`**: 함수 등록 코드가 늘고, 조회 결과도 엔티티가 아닌 읽기 모델이라 SQL이 더 단순함.

## Cautions when touching this

- `item`의 FULLTEXT 인덱스를 다시 만들 때도 같은 세션에서 `innodb_ft_enable_stopword=OFF`를 먼저 둔다. 아니면 `AI` 같은 검색이 결과를 잃는다.
- 피드에서 온 값은 템플릿에서 `th:text`로만 출력한다(R-02).
- 원자성은 `ALTER` 한 문장의 범위다. V2가 실패하면 먼저 `SHOW CREATE TABLE item`으로 `listed_at`과 두 인덱스가 있는지 보고 Flyway 이력과 대조한다. `ALTER` 자체가 실패해 셋 다 없으면 `flyway repair`로 실패 행을 지우고 원인을 고친 뒤 다시 시작한다. 셋 다 있으면(`ALTER` 뒤 세션 초기화나 이력 기록에서 실패) 다시 실행하지 말고 이력을 성공으로 맞춘다.
