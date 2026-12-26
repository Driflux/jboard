---
issue: 6
area: monitoring
summary: 수집·HTTP·JVM·DB 지표(Micrometer, Prometheus), compose의 Prometheus·Grafana, Discord 알림의 설계
status: confirmed
date: 2026-12-26
paths:
  - compose.yaml
  - monitoring/**
  - build.gradle.kts
  - src/main/resources/application.properties
  - src/main/java/io/github/driflux/jboard/collector/CollectMetrics.java
  - src/main/java/io/github/driflux/jboard/alert/**
  - src/main/resources/db/migration/V6__create_alert_state.sql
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

## Follow-up (2026-12-26, compose의 Prometheus·Grafana)

| Decision | Reason |
|---|---|
| 이미지는 `prom/prometheus:v3.17.0`, `grafana/grafana:13.4.1`. 둘 다 `linux/arm64` 매니페스트를 확인함 | R-06. 버전을 고정해 재현 가능하게 |
| Prometheus는 compose 내부망에서 `app:8081/actuator/prometheus`를 15초마다 수집하고 15일 보존. 호스트 포트를 열지 않음. Grafana는 `127.0.0.1:3000`에만 엶 | 지표와 대시보드를 외부에 열지 않음. Grafana를 Tunnel로 열지는 배포(#7)에서 정함 |
| 데이터 소스·대시보드·경보는 `monitoring/grafana/provisioning/**`과 `monitoring/grafana/dashboards/jboard.json` 파일로 프로비저닝. 화면에서 고칠 수 없게 둠(`allowUiUpdates: false`, `editable: false`) | 대시보드가 저장소에 남아 리뷰와 복구가 됨. 화면에서 고친 내용이 다음 기동 때 사라지는 혼란을 막음 |
| 대시보드: 서버 응답, 수집 성공률·304 비율·새 글(1시간), HTTP 5xx 비율, 수집 결과 추이, 수집 실패율, 수집 소요 시간 p95·평균, 시간당 새 글, HTTP p95(`/actuator` 제외), HTTP 4xx·5xx 비율, JVM 메모리·스레드·GC, DB 커넥션 | 이슈 #6의 지표 목록 |
| "서버 응답 없음"은 Grafana 경보: `max(up{job="jboard"}) < 1`이 2분 이어지면 발생. 데이터 없음·조회 오류도 경보. 연락처는 Discord, 주소는 `JBOARD_DISCORD_WEBHOOK_URL`(프로비저닝 파일의 환경 변수 치환) | 앱이 멈추면 앱이 스스로 알릴 수 없음. 로컬 compose에서 앱 컨테이너를 멈추고 약 4분 뒤 Grafana가 Discord 형식 요청을 보내는 것을 확인함 |
| 반복 간격 52주, 해제 메시지는 보냄 | 상태가 바뀔 때만 알림(MVP 방향 ADR)에 가깝게: 보통은 발생과 해제 한 번씩. Grafana에는 "다시 보내지 않음" 설정이 없어 간격은 유한하고, 장애가 Grafana 내장 Alertmanager의 알림 기록 보존 기간보다 길게 이어지면 다시 보낼 수 있음(보존 기간에서의 동작은 확인하지 않음). 앱 전체가 멈춘 장애에서 드문 재통지는 받아들임 |
| HTTP 에러율 식은 `(오류 요청률 or vector(0)) / (전체 요청률 > 0)`. 요약(stat) 패널은 모두 즉시 조회의 마지막 값. 서버 응답을 제외한 요약 네 식 끝에 `and on() (max(up{job="jboard"}) == 1)`을 붙임 | 오류 시계열이 아직 없으면 0%로, 요청 자체가 없으면 데이터 없음으로 구분. 최근 구간에 요청이 없으면 예전 값이 남지 않고 데이터 없음으로 보임(Codex 1·2회차 지적). 대상이 사라져도 `rate`·`increase`는 구간(1시간, 5분) 안에 남은 이전 표본으로 중단 전 값을 계산하므로, 서버 응답이 1일 때만 요약을 내보내 대상이 사라지면 데이터 없음으로 보이게 함(리뷰 지적). promtool 합성 표본(up 1, 1, 1, 0)으로 응답 중에는 값이, 중단 시점에는 빈 결과가 나오는 것을 확인 |
| `JBOARD_DISCORD_WEBHOOK_URL`이 비면 compose가 시작하지 않음(`${...:?}`). `.env.example`에는 이름만 둠 | Grafana는 빈 Discord 주소에서 프로비저닝이 실패해 시작하지 않음(로컬 compose로 확인). 경보 없이 조용히 도는 대신 배포 때 바로 알아챔 |
| `MonitoringProvisioningTests`: 대시보드와 경보 식이 고르는 지표가 모두 앱의 `/actuator/prometheus`에 있는지, 모든 선택자가 Prometheus 작업 이름(`job="jboard"`)을 쓰는지, 수집 대상 포트가 `management.server.port`와 같은지 확인 | 지표 이름·포트를 바꿔 대시보드가 조용히 비는 일을 빌드에서 잡음. `monitoring/`을 테스트 작업 입력으로 등록해 파일만 바뀌어도 다시 검사함 |

남은 위험: Prometheus와 Grafana도 앱과 같은 서버에 있어 서버 전체가 꺼지거나 네트워크가 끊기면 "서버 응답 없음" 경보도 나가지 않는다. 외부 업타임 확인은 배포(#7) 이후에 정한다.

## Follow-up (2026-12-26, Discord 알림)

| Decision | Reason |
|---|---|
| 알림 전송은 `Notifier` 인터페이스(`send(message)`가 성공 여부를 돌려줌) 뒤에 두고, 구현은 Discord 웹훅 `DiscordNotifier` 하나. 웹훅 주소는 환경 변수 `JBOARD_DISCORD_WEBHOOK_URL`만(`jboard.alert.discord-webhook-url`로 바인딩). 비어 있으면 알림 내용을 로그에만 남김 | 비밀값은 환경 변수로만(R-03). 테스트는 WireMock을 웹훅으로 씀. compose는 Grafana 쪽에서 값이 없으면 시작하지 않으므로 운영에서는 항상 있음. compose 밖 개발 실행은 웹훅 없이도 뜸 |
| 본문은 `{"content": ..., "allowed_mentions": {"parse": []}}`. 출처 한 줄씩 2,000자 안의 메시지로 묶고(넘치는 줄은 자름), 메시지 하나가 성공할 때마다 그 메시지에 든 출처만 기록함. 실패하면 거기서 멈추고 다음 검사에서 남은 출처만 다시 보냄. 2xx가 아니거나 연결에 실패하거나 응답 전체(헤더와 본문)가 10초 안에 끝나지 않으면 실패. 기한을 넘기면 요청을 취소함. 웹훅 주소는 시작할 때 http(s) 주소인지, 포트를 적었다면 1~65535인지 검사하고, 틀리면 주소를 담지 않은 오류로 시작하지 않음. 로그에 웹훅 주소를 남기지 않음 | Discord 메시지 길이 한도. 앞 메시지가 성공하고 뒤 메시지가 실패해도 이미 알린 출처를 다시 보내지 않음(Codex 1회차 지적). 출처 이름·오류 문구에 `@everyone`이 있어도 멘션이 되지 않음. 웹훅 주소 자체가 비밀값이라 예외·로그에 남지 않게. `HttpRequest.timeout`은 응답 헤더를 받을 때까지만 적용되어, 웹훅이 헤더만 보내고 본문을 끝내지 않으면 같은 스케줄러의 수집과 알림이 함께 멈춤. 수집기(`FeedFetcher`)처럼 `sendAsync`의 응답 전체에 기한을 둠(리뷰 지적, `slowWebhookBodyDoesNotBlockCollection`). `java.net.URI`는 포트 범위를 검사하지 않아 `:65536` 같은 주소가 시작 검사를 통과했음(리뷰 지적) |
| 상태가 바뀔 때만 알림. 마지막으로 본 상태를 `alert_state(subject, state, digest_pending)`에 저장하고 5분(`jboard.alert.check-interval`)마다 비교함. 대상은 출처(`source:<id>`)와 새 글 흐름(`new-items`) | 재시작해도 같은 상태를 다시 알리지 않음. 출처 행을 지우지 않으므로(보관) 외래 키 없이 문자열 키 하나로 둠 |
| 출처 상태는 `SourceRows`(#5 판단 규칙)를 그대로 씀. 끊김으로 바뀐 출처는 그 검사에서 한 메시지로 바로 보냄. 보내기에 실패하면 상태를 저장하지 않아 다음 검사에서 다시 보냄 | 대시보드와 알림의 판단이 같음. "끊김 전환 즉시"(MVP 방향 ADR) |
| 불안정·휴면으로 바뀌면 `digest_pending`만 표시하고, 매일 09:00(Asia/Seoul, `jboard.alert.digest-cron`)에 보냄. 요약 직전에 검사를 한 번 돌려 지금 상태를 기록한 뒤, 기록된 상태가 지금 상태와 같고 표시가 남은 출처만 묶음. 보낸 메시지의 출처만 표시를 지움. 보낼 것이 없으면 보내지 않음 | "불안정·휴면은 하루 요약". 하루 안에 회복한 출처는 빠짐. 마지막 검사와 요약 사이에 불안정에서 휴면으로 바뀐 출처를 다음 날 다시 알리지 않음(Codex 1회차 지적) |
| 처음 보는 출처는 지금 상태를 기록만 하고, 끊김이면 알리고 불안정·휴면이면 요약 대상. 주소 이전·일시정지·정상으로 바뀌는 것과 회복은 알리지 않음. 보관 출처는 보지 않음 | 이슈 #6의 알림 목록만 보냄. 회복 알림은 범위에 없음 |
| "새 글 1시간 0건"은 수집 중(`ACTIVE`) 출처가 하나 이상인데 최근 1시간(`jboard.alert.quiet-window`) 동안 저장한 글(`collected_at`)이 없을 때 0건 상태로 바뀌며 한 번 알림. 글이 다시 들어오면 기록만 바꾸고 알리지 않음. 조회는 `EXISTS`와 `item(collected_at)` 인덱스(V6) | 수집할 출처가 없을 때 경보가 울리지 않게. 상태가 바뀔 때만. 5분마다 도는 조회가 글 수에 비례하지 않게 |
| 검사와 요약은 `@Scheduled`라 수집 스케줄과 같은 스위치(`jboard.collector.scheduling-enabled`)로 켜짐. compose는 `JBOARD_COLLECTOR_SCHEDULING_ENABLED`(기본 `false`)를 앱에 넘김. 첫 검사는 시작하고 검사 간격만큼 뒤 | 수집이 꺼져 있으면 새 글 0건이 당연하므로 알림도 끔. 오래 멈췄다 다시 뜬 직후 첫 수집이 끝나기 전에 "새 글 0건"을 보내지 않게 |
| "서버 응답 없음"은 앱이 아니라 Grafana 경보(앞 Follow-up) | 앱이 멈추면 앱이 알릴 수 없음 |

완료 기준("출처를 일부러 실패시켜 Discord 알림을 받는다")은 실제 Discord 없이 `DiscordAlertTests`가 확인한다. 404를 내는 출처를 기준값만큼 실제로 수집해 끊김으로 만든 뒤 검사하면 WireMock 웹훅이 메시지 하나를 받고, 다시 검사해도 더 받지 않는다. 실제 Discord 채널 수신은 확인하지 않았다.

남은 위험: 보낸 뒤 기록하기 전에 프로세스가 죽으면 다시 뜬 뒤 같은 알림을 한 번 더 보낼 수 있다(적어도 한 번 전달). 알림을 잃는 쪽보다 낫다고 보고 받아들인다.

## Rejected alternatives

- **출처 ID를 지표 태그로**: 출처가 늘면 시계열이 늘고, 출처 상태는 관리자 화면이 맡음.
- **새 글 0건과 출처 끊김도 Grafana 경보로**: 출처 상태는 지표로 내보내지 않기로 했고(출처별 태그 없음), #5의 판단 규칙을 그대로 써야 함. 새 글 0건만 Grafana로 옮기면 알림 경로가 둘로 나뉨.
- **Alertmanager 컨테이너**: 경보가 하나뿐이라 Grafana 내장 경보로 충분하고 컨테이너가 하나 줄어듦.
- **공개 포트에서 `/actuator/**`를 Spring Security로 막기**: 설정 실수 하나로 지표가 공개됨. 포트 분리는 네트워크 단에서 막힘.

## Cautions when touching this

- `management.server.port`를 바꾸면 Prometheus 수집 대상 포트도 같이 바꾼다.
- 테스트에서 지표 내보내기는 기본으로 꺼져 있다. 지표를 확인하는 테스트는 `@AutoConfigureMetrics`를 붙인다.
