# 리팩토링 4단계: 나머지 Java 어댑터 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** KISTA·텔레그램·heartbeat·스크래퍼 어댑터의 설정을 검증되는 record로 받고, 한 클래스에 섞인 역할을 나눈다.

**Architecture:** 어댑터 패키지마다 `*Properties` record를 두고 생성자로 받는다. 텔레그램은 전송과 메시지 조립, 스크래퍼는 호출·응답 검증·날짜 해석을 나눈다.

**Spec:** `docs/superpowers/specs/2026-12-22-modular-refactoring-design.md` (4단계, 동작 변경 표 5·6번)

## Global Constraints

- 동작 변경은 둘뿐이다: 필수 변수(`KISTA_URL`·`INTERNAL_API_TOKEN`·`TELEGRAM_BOT_TOKEN`·`TELEGRAM_CHAT_ID`, 빈 값을 준 `SCRAPER_URL`)가 비면 기동 실패, 매매 알림 제목은 "✅ Fanding 매매표 판독 완료".
- 그 밖의 요청 URL·헤더·본문, 알림·예외 문구는 그대로 둔다. `HEARTBEAT_URL`은 비어도 된다.
- `application.yml`의 필수 변수는 `${VAR:}`로 둔다(변수가 아예 없을 때도 검증에 걸리게). 주석은 `//` 인라인만. push 금지.

## Review Focus

1. 변수가 빈 값일 때와 아예 없을 때 모두 기동에 실패하는가 → Task 1
2. 토큰과 heartbeat 주소가 설정 `toString()`에 드러나지 않는가 → Task 1
3. 전송 실패 메시지에서 봇 토큰이 가려지고 원인 체인이 없는가 → 기존 테스트
4. 메시지 조립이 제목 말고는 글자 단위로 같은가 → Task 2
5. 제목 날짜 우선·연도 해석·날짜 없음 실패가 그대로인가 → Task 3

---

### Task 1: 설정을 record로 받는다
- [x] 테스트 먼저: 필수 변수마다 빈 값·없음이면 기동 실패, 모두 있으면 성공, 비밀값 가림(`RequiredEnvironmentTest`, 실제 `application.yml` 기준).
- [x] `KistaProperties`, `TelegramProperties`, `HeartbeatProperties`, `ScraperProperties`. 테스트의 `ReflectionTestUtils.setField` 제거.
- [x] ArchUnit: `@Value` 필드 금지, 아웃바운드 어댑터 클래스는 public 금지.

### Task 2: 텔레그램 전송과 메시지 조립을 나눈다
- [x] 매매 알림 전문을 고정하는 테스트를 기존 코드에서 통과시킨 뒤 옮긴다.
- [x] `TelegramClient`(전송·토큰 마스킹), `TelegramMessages`(순수 조립), `TelegramAdapter`(포트 구현).

### Task 3: 스크래퍼 응답 검증과 날짜 해석을 나눈다
- [x] `ScrapeResponse`(성공 여부·매매표 이미지), `PostDateResolver`(제목 M/D → postDate), `SidecarFailure`(실패 요약).
