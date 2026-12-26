---
issue: 5
area: source-health
summary: 출처 상태(정상·불안정·끊김·휴면·주소 이전·일시정지) 판단, 관리자 설정 기준값, 상태 대시보드의 설계
status: confirmed
date: 2026-12-26
paths:
  - src/main/java/io/github/driflux/jboard/source/**
  - src/main/java/io/github/driflux/jboard/admin/**
  - src/main/resources/templates/admin/**
  - src/main/resources/db/migration/V4__add_source_health_thresholds.sql
related:
  - docs/adr/20261205-mvp-direction-stack.md
  - docs/adr/2-rss-collector.md
  - docs/adr/4-admin.md
---

# 출처 상태 판단과 상태 대시보드

## Background

블로그 삭제, 차단, 휴면처럼 조용히 끊기는 출처를 관리자가 알아채야 한다(이슈 #5). MVP 방향 ADR에서 상태는 정상·불안정·끊김·휴면·주소 이전·일시정지, 기준값은 관리자 화면에서 전체 기본값과 출처별 덮어쓰기로 정했다. 관리자 ADR(`4-admin.md`)에서 일시정지는 `source.lifecycle`에서 읽고, 나머지는 수집 기록에서 계산하기로 했다.

완료 기준: 404를 내는 테스트 출처가 끊김으로 전환된다.

## Decision and reasons

| Decision | Reason |
|---|---|
| PR 3개를 관리자 스택 위에 쌓음: 상태 판단과 대시보드 → 기준값 관리 화면 → 주소 이전 제안 | 판단 규칙과 저장 구조가 화면과 주소 이전의 기반 |
| 상태는 저장하지 않고 목록을 읽을 때 `lifecycle`, 연속 실패 횟수, 마지막 새 글, 등록 시각, 기준값으로 계산함(`SourceHealth.of`) | 저장하면 기준값을 바꾸거나 시간이 지나 휴면이 되는 순간 값이 낡고, 다시 계산하는 작업이 따로 필요함. 판단 규칙이 순수 함수 하나라 단위 테스트로 경우를 모두 확인함 |
| 우선순위: 일시정지·보관(관리자가 정한 값) > 끊김 > 불안정 > 휴면 > 정상 | 수집하지 않는 출처의 실패 기록은 의미가 없음. 실패는 휴면보다 급함. 불안정 기준이 끊김 기준 이상이면 불안정 단계 없이 끊김이 됨 |
| 불안정·끊김은 연속 실패 횟수로만 판단. 404·410도 다른 실패와 같이 셈 | 배포 실수나 CDN 설정으로 생기는 일시적인 404가 흔함. 백오프(60·120·240·480분)라 기본값 5회면 첫 실패 뒤 약 15시간에 끊김. 더 빨리 알고 싶은 출처는 기준값으로 줄임 |
| 휴면은 마지막 새 글(그 출처 글의 `MAX(listed_at)`), 글이 없으면 등록 시각부터 휴면 일수가 지났을 때 | `listed_at`은 게시 시각과 수집 시각 중 이른 값이라, 오래 쉰 블로그를 등록하면 첫 수집 뒤 바로 휴면이 되고 미래 게시 시각으로 휴면을 피하지 못함. 조회용 인덱스 `item(source_id, listed_at)` 추가 |
| 기준값은 `health_threshold` 한 행(전체 기본값)과 `source`의 같은 이름 nullable 열(출처별 덮어쓰기). 초기 기본값(불안정 2회, 끊김 5회, 휴면 90일)은 마이그레이션 데이터로 넣음 | CLAUDE.md "판단 기준값은 관리자 설정". 코드에 기준값 상수를 두지 않음. 한 행은 `CHECK (id = 1)`로 보장. 기준값은 양쪽 모두 `CHECK (... >= 1)`(덮어쓰기의 NULL은 허용): 0이면 실패가 없는 출처도 끊김이 됨 (Codex 리뷰 1회차 지적). 화면에서 바꾸는 기능은 다음 PR |
| 새로 등록하고 아직 수집하지 않은 출처는 정상 | 실패 근거가 없음. 글이 없는 채 휴면 일수가 지나면 휴면 |
| 대시보드는 기존 출처 목록을 넓힘: 상태 열에 수집 여부 대신 상태를 보이고, 마지막 새 글 열과 상태별 출처 수를 더함. 마지막 성공·연속 실패·최근 오류는 기존 열 | 상태에 일시정지·보관이 들어 있어 두 열을 두면 겹침. 끊김은 오류 색, 불안정·휴면은 굵게 |
| 읽기 모델 `SourceRows`·`SourceRow`를 `admin`에서 `source` 패키지로 옮김 | 알림(#6)이 같은 상태 계산을 씀 |

## Rejected alternatives

- **상태 열을 저장하고 수집할 때 갱신**: 기준값 변경과 시간 경과(휴면)를 반영하려면 주기적인 재계산이 또 필요함.
- **404·410이면 바로 끊김**: 일시적인 404에도 끊김이 되고, 횟수 기준과 별개의 규칙이 생김.
- **기준값을 `application.properties`에**: 관리자 화면에서 바꾸고 출처별로 덮어써야 함(MVP 방향 ADR).

## Cautions when touching this

- 상태는 DB 열이 아니다. SQL로 상태별 출처를 찾으려면 `SourceHealth.of`와 같은 규칙을 써야 하므로, 판단은 `SourceRows`를 거친다.
- 기준값 기본 행(`health_threshold.id = 1`)이 없으면 목록을 그릴 수 없다. 행을 지우지 않는다.
