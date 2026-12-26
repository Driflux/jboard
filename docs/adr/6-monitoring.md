---
issue: 6
area: monitoring
summary: 수집·HTTP·JVM·DB 지표(Micrometer, Prometheus), compose의 Prometheus·Grafana, Discord 알림의 설계
status: confirmed
date: 2026-12-26
paths:
  - build.gradle.kts
  - src/main/resources/application.properties
  - src/main/java/io/github/driflux/jboard/collector/CollectMetrics.java
related:
  - docs/adr/20261205-mvp-direction-stack.md
  - docs/adr/2-rss-collector.md
  - docs/adr/5-source-health.md
---

# 모니터링과 알림: Prometheus, Grafana, Discord

## Background

시스템과 수집 상태를 지표로 보고, 문제를 알림으로 받는다(이슈 #6). MVP 방향 ADR에서 모니터링은 Prometheus + Grafana(시스템), 관리자 화면(출처)으로 나누고, 알림은 Discord로 끊김 전환 즉시, 불안정·휴면은 하루 요약, 상태가 바뀔 때만 보내기로 정했다. 출처 상태 판단은 `5-source-health.md`에 있다.

완료 기준: 출처를 일부러 실패시켜 Discord 알림을 받는다.

## Decision and reasons

| Decision | Reason |
|---|---|
| PR 3개를 출처 상태 스택 위에 쌓음: 지표 → compose의 Prometheus·Grafana(대시보드, 앱 응답 없음 경보) → 앱의 Discord 알림 | 지표가 대시보드와 경보의 기반. 알림은 출처 상태 판단(#5)을 씀 |
| 수집 지표는 Timer `jboard.collect`(태그 `outcome`: `fetched`, `not_modified`, `failed`, 퍼센타일 히스토그램)와 Counter `jboard.items.new` | 성공·실패율, 304 비율, 소요 시간 p95가 Timer 하나의 개수와 버킷에서 나옴. 태그 값이 3개라 시계열이 적음. 출처별 태그는 달지 않음(출처 단위 상태는 관리자 화면, MVP 방향 ADR) |
| 수집 시간은 출처 하나의 가져오기·파싱·저장·기록 전체. 실패는 주소 오류, 가져오기 실패, 파싱 실패, 예상하지 못한 예외를 모두 포함 | 관리자 화면의 연속 실패와 같은 기준. 수집 중 주소가 바뀌어 결과를 버린 경우도 가져오기 결과로 셈 |
| 시간은 `finally`에서 한 번 기록하고, 정상으로 끝나기 전에는 결과를 `failed`로 둠. 새 글 수는 글 하나의 트랜잭션이 커밋될 때마다 1씩 셈 | DB가 끊겨 실패 기록까지 예외를 던져도 실패율에 잡힘. 일부 글만 커밋되고 예외가 나도 지표가 실제 저장 건수와 같음(Codex 1회차 지적) |
| 세 outcome의 Timer와 Counter를 시작할 때 등록함(`CollectMetrics`) | 수집 전에도 시계열이 있어 대시보드와 경보 식이 비지 않음 |
| HTTP p95·에러율은 `http.server.requests`(퍼센타일 히스토그램 켬), JVM과 DB 커넥션은 Micrometer 기본 바인더(`jvm_*`, `hikaricp_*`) | 분위수를 앱에서 미리 계산하지 않아 Prometheus에서 구간을 바꿔 볼 수 있음 |
| actuator는 관리 포트 8081로 분리하고 `health`, `prometheus`만 노출. 공개 포트(8080)의 `/actuator/**`는 404 | Cloudflare Tunnel(#7)은 8080만 가리키므로 지표가 외부 공개 경로에 나가지 않음. 같은 포트에서 경로로 막으면 보안 설정과 프록시 설정이 함께 맞아야 함. 테스트(`HealthEndpointTests`)가 두 포트를 확인 |
| 헬스 체크 주소가 `:8081/actuator/health`로 바뀜 | 배포(#7)의 헬스 체크는 관리 포트를 씀 |

## Rejected alternatives

- **출처 ID를 지표 태그로**: 출처가 늘면 시계열이 늘고, 출처 상태는 관리자 화면이 맡음.
- **공개 포트에서 `/actuator/**`를 Spring Security로 막기**: 설정 실수 하나로 지표가 공개됨. 포트 분리는 네트워크 단에서 막힘.

## Cautions when touching this

- `management.server.port`를 바꾸면 Prometheus 수집 대상 포트도 같이 바꾼다.
- 테스트에서 지표 내보내기는 기본으로 꺼져 있다. 지표를 확인하는 테스트는 `@AutoConfigureMetrics`를 붙인다.
