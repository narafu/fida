# 리팩토링 2단계: 실행 흐름 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 스케줄러·웹·서비스에 흩어진 실행 책임을 나누고, 동시 실행을 막고, 실패 알림을 application 한 곳으로 모은다.

**Architecture:** `TradingRunService`가 실행을 총괄한다(동시 실행 차단, 실패 알림, heartbeat). `TradingPipeline`은 단계 순서와 재시도 상태만 안다. 스케줄러는 시각과 재시도 예약만, 웹은 HTTP 변환만 한다.

**Tech Stack:** Java 25, Spring Boot 4.2, ArchUnit 1.5.1, JUnit 5, Mockito

**Spec:** `docs/superpowers/specs/2026-12-22-modular-refactoring-design.md` (동작 변경 표 2·3·4번)

## Global Constraints

- 동작 변경은 표 2·3·4번뿐이다. cron, 20분 재시도, 단계 순서, 재시도 범위, 텔레그램 문구, heartbeat 조건은 그대로다.
- 스케줄 실행의 알림 단계 이름은 `FIDA scheduler`, `FIDA scheduler 재시도` 그대로. 수동 실행은 `수동 실행`.
- 도메인 예외의 HTTP 상태·제목·상세는 그대로(503/422). 새로 생기는 것은 409 하나, 바뀌는 것은 내부 오류(500 고정 문구).
- 주석은 한국어 `//` 인라인만. push 금지.

## 정한 것 (설계가 열어 둔 부분)

- 거절된 수동 실행은 409로만 답하고 텔레그램 알림은 보내지 않는다. 실패한 것이 아니라 다른 실행이 진행 중인 것이다.
- 거절된 스케줄 실행은 실패로 알리고 07:20에 재시도한다. 07:20 재시도는 거절하지 않고 앞 실행이 끝나기를 최대 20분 기다린다(리뷰 반영 — 거절하면 앞 실행까지 실패했을 때 그날 자동 실행이 남지 않는다).
- 거절된 실행은 진행 중인 실행의 재시도 상태를 건드리지 않는다.

## Review Focus

1. 실행이 예외로 끝난 뒤에도 다음 실행이 가능한가 → Task 2
2. 수동 실행 중 07:00이 되면 재시도가 예약되고, 수동 실행이 성공하면 07:20 재시도는 건너뛰는가 → Task 2
3. 수동 실행 실패 알림이 정확히 1회인가(서비스와 웹에서 이중으로 나가지 않는가) → Task 2, 3
4. KISTA 연결 실패·5xx·id 없는 응답이 모두 `KistaException`이고 문구가 전과 같은가 → Task 1
5. Spring 표준 4xx(없는 경로, 잘못된 메서드)가 그대로 4xx인가 → Task 3

---

### Task 1: KISTA 예외 변환을 어댑터로 옮긴다

- [x] `KistaAdapterTest`: 4xx(409 제외)·5xx·연결 실패·id 없는 응답이 `KistaException`이고 메시지가 `KISTA 전송 실패 tradeDate=2024-01-15: `로 시작함을 먼저 쓰고 실패를 확인한다.
- [x] `KistaAdapter.sendOrders`가 409 외 모든 실패를 `KistaException`으로 바꾼다. 서비스의 try/catch를 없앤다. 통과 확인, 커밋.

### Task 2: 실행 총괄과 파이프라인을 나누고 동시 실행을 막는다

**Interfaces:**
- `ProcessTradingRecordUseCase`: `void runManually()`(실패 시 예외), `boolean runScheduled()`(성공 여부), `void retryScheduled()`
- `TradingPipeline`: `void process()`, `void retryFailedSteps()` — 기존 `TradingRecordService`의 이름을 바꾼 것
- `RunState`(sealed: `Incomplete`, `Succeeded`, `PartiallyFailed`), `PipelineStep`(enum) — package-private
- `domain/exception/RunInProgressException`

- [x] `TradingRunServiceTest`를 먼저 쓴다: 수동 성공/실패(알림 1회·예외 전파·heartbeat 없음), 스케줄 성공/실패, 재시도, 실행 중 거절·대기(스레드 둘로 실제 겹치게), 실패 후 재실행 가능.
- [x] 구현하고 스케줄러를 줄인다. `KistaFailureRetryTest`에 "수동 실행 중 07:00" 시나리오를 더한다. 통과 확인.

### Task 3: 웹은 HTTP 변환만 한다

- [x] 웹 테스트를 MockMvc로 바꿔 예외별 상태·제목·상세, 409, 내부 오류 고정 문구, 표준 4xx를 검증한다.
- [x] `GlobalExceptionHandler`에서 알림과 도달하지 않는 핸들러(`HttpStatusCodeException`·`RestClientException`·`IllegalArgumentException`·`IllegalStateException`)를 없앤다.
- [x] ArchUnit: 인바운드 어댑터는 application에서 `port.input`만 쓴다. `CLAUDE.md` 두 곳 갱신. `check` 통과, 커밋.
