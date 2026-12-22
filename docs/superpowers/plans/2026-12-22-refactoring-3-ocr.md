# 리팩토링 3단계: OCR Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 프롬프트를 리소스로 분리하고, 재시도 흐름을 읽기 쉽게 나누고, 설정을 생성자로 받는다.

**Architecture:** `GeminiClient`는 모든 HTTP 오류를 도메인 예외로 바꾼다. 다시 요청하면 회복될 수 있는 실패는 `RetryableOcrException` 하나로 모아 어댑터의 반복문이 한 가지만 잡는다.

**Tech Stack:** Java 25, Spring Boot 4.2(`spring-boot-starter-validation` 추가), JUnit 5

**Spec:** `docs/superpowers/specs/2026-12-22-modular-refactoring-design.md` (3단계, 동작 변경 표 5번)

## Global Constraints

- 프롬프트·Gemini 모델·요청 본문·보정 규칙·경고 문구·실패 알림 문구는 바꾸지 않는다.
- 재시도 예산 3회, 503만 60초 대기, 파싱·표 구조 오류는 즉시 재요청 — 그대로.
- 동작 변경: `GEMINI_API_KEY`가 빈 값이면 기동 실패(표 5번). 스레드가 중단되면 재요청하지 않고 끝낸다(설계 3단계).
- `OcrReplayRunner`는 고치지 않는다(`GeminiClient.PROMPT` 유지). 주석은 `//` 인라인만. push 금지.

## Review Focus

1. 프롬프트가 옮기기 전과 바이트 단위로 같은가(끝 개행 포함) → Task 1
2. "보유 0 + 매도" 결과가 1·2번째에 나오고 3번째가 실패해도 마지막 의심 결과를 쓰는가 → 기존 테스트
3. 503이 섞인 뒤 파싱 오류로 끝나면 파싱 오류 문구가, 503으로 끝나면 503 문구가 나가는가 → Task 3
4. `OCR_ARCHIVE_PATH`가 비어도 기동은 되는가(필수값이 아니다) → Task 2
5. API 키가 로그·예외·`toString()`에 드러나지 않는가 → Task 2

---

### Task 1: 프롬프트를 리소스로 옮긴다
- [ ] 현재 `PROMPT`의 SHA-256을 고정하는 테스트를 먼저 넣고 통과를 확인한다.
- [ ] `src/main/resources/ocr/gemini-prompt.txt`에서 읽는다. 파일 끝 개행은 읽을 때 지운다. 같은 해시로 통과, 커밋.

### Task 2: 설정을 record로 받는다
- [ ] `GeminiProperties(@NotBlank String apiKey, @DefaultValue("60s") Duration retryDelay)`, `OcrArchiveProperties(String archivePath)`. `toString()`은 키를 가린다. `@ConfigurationPropertiesScan`.
- [ ] 빈 키면 기동 실패, 빈 보관 경로면 기동 성공 테스트. OCR 테스트의 `ReflectionTestUtils` 제거. 커밋.

### Task 3: 재시도 흐름을 나눈다
- [ ] 테스트 먼저: 중단되면 1회만 호출하고 실패, 마지막 실패 종류별 문구.
- [ ] `RetryableOcrException`(파싱·표 구조), 하위 `GeminiUnavailableException`(503)으로 나누고 어댑터 반복문을 정리한다.
- [ ] 라벨 정규화 중복, 같은 응답을 두 번 남기는 로그, 던지기 직전의 중복 `log.error`, 데이터를 포맷 문자열로 쓰는 로그를 정리한다. 패키지 안에서만 쓰는 클래스는 package-private. `check` 통과, 커밋.
