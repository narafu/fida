# 리팩토링 1단계: 도메인·포트 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 포트를 application 레이어로 옮기고, 흩어진 판정 하나와 항상 1장인 이미지 목록을 정리한다. 동작은 바꾸지 않는다.

**Architecture:** 포트는 `application/port/input|output`에 둔다. 도메인 값만으로 정해지는 "보유 0인데 매도 있음"은 `ParsedOrder`가 답한다. 이미지는 스크래퍼부터 Gemini 호출까지 `byte[]` 하나로 흐른다.

**Tech Stack:** Java 25, Spring Boot 4.2, ArchUnit 1.5.1, JUnit 5

**Spec:** `docs/superpowers/specs/2026-12-22-modular-refactoring-design.md`

## Global Constraints

- 동작 변경 없음. 예외 종류·알림 문구·경고 문구·Gemini 요청 본문이 그대로여야 한다.
- 포트 이동 커밋에는 패키지·import·규칙·문서 변경만 담는다.
- 보관 파일명 `image-1.bin`은 유지한다(`OcrReplayRunner`가 읽는다). `OcrReplayRunner`는 고치지 않는다.
- 주석은 한국어 `//` 인라인만. push 금지.

## Review Focus

1. Gemini 요청의 `parts`가 [프롬프트, 이미지 1개] 순서와 내용 그대로인가 → Task 3 Step 1
2. 이미지가 4장 이상인 글에서도 3번째만 쓰는가 → 기존 `scrape_uses_only_third_image_when_extra_images_attached`
3. `holdings`가 0이고 매도가 없으면 정상인가 → Task 2 Step 1
4. 인바운드 어댑터가 서비스 구현체를 쓰면 여전히 ArchUnit이 막는가 → Task 1 Step 3
5. 경고 알림의 개수·순서가 그대로인가 → 기존 `OcrResultReconcilerTest`

---

### Task 1: 포트를 `application/port`로 옮긴다

**Files:** `domain/port/in/*` → `application/port/input/`, `domain/port/out/*` → `application/port/output/`, 이를 import하는 파일 전부, `HexagonalArchitectureTest.java`, 루트 `CLAUDE.md`

- [ ] **Step 1:** ArchUnit 규칙 추가 — 이름이 `UseCase`로 끝나면 `application.port.input`, `Port`로 끝나면 `application.port.output`에 있어야 한다. 실행해서 실패를 확인한다.
- [ ] **Step 2:** `git mv`로 옮기고 package·import를 바꾼다. 인바운드 어댑터 규칙의 금지 대상을 `application..`에서 `application.service..`로 좁힌다.
- [ ] **Step 3:** `spotlessApply` 후 전체 테스트 통과. 인바운드 어댑터에 서비스 의존을 임시로 넣어 규칙이 실패하는 것을 확인하고 되돌린다.
- [ ] **Step 4:** `CLAUDE.md` 구조 설명과 규약 표 갱신, 커밋.

### Task 2: "보유 0인데 매도 있음" 판정을 `ParsedOrder`로 모은다

**Interfaces:** Produces `boolean ParsedOrder.hasSellWithoutHoldings()`

- [ ] **Step 1:** `DomainModelTest`에 테스트 추가 — (보유 0·매도 있음) true, (보유 1·매도 있음) false, (보유 0·매도 없음) false. 컴파일 실패를 확인한다.
- [ ] **Step 2:** 메서드를 만들고 `requireSubmittable()`, `GeminiVisionAdapter`, `OcrResultReconciler.reconcile()`이 쓰게 한다. 보정기는 `ParsedOrder`를 만든 뒤 로그를 남긴다.
- [ ] **Step 3:** 도메인·OCR 테스트 통과, 커밋.

### Task 3: 이미지 목록을 이미지 하나로 바꾼다

**Interfaces:** `ScrapedPost(..., byte[] image)`, `OcrPort.analyze(byte[] image)`, `GeminiClient.generate(byte[] image)`, `OcrArchive.begin(byte[] image)`

- [ ] **Step 1:** 시그니처를 바꾸기 전에 `GeminiVisionAdapterTest`에 요청 본문 고정 테스트 추가 — `parts` 길이 2, `[0].text`가 `GeminiClient.PROMPT`, `[1].inline_data`가 `image/png`와 Base64 값. 현재 코드에서 통과를 확인한다(동작 보존 기준).
- [ ] **Step 2:** 운영 코드와 테스트의 시그니처를 바꾼다. 이미지가 null이면 기존처럼 `IllegalArgumentException`.
- [ ] **Step 3:** `check` 통과, 커밋.
