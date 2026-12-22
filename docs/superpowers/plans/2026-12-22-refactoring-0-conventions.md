# 리팩토링 0단계: 규약과 안전망 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 날짜·분수 오독 버그를 고치고, 이후 덩어리가 따를 규약을 문서와 자동 검사로 고정한다.

**Architecture:** 버그 수정은 `CommaBigDecimalDeserializer` 한 곳에서 한다. import 순서는 Spotless, 의존 방향은 ArchUnit이 검사하고, 아직 지키지 못하는 규약은 `CLAUDE.md`에 켤 덩어리와 함께 적는다.

**Tech Stack:** Java 25, Gradle 9.9.4, Spotless 8.12.0, ArchUnit 1.5.1, JUnit 5

**Spec:** `docs/superpowers/specs/2026-12-22-modular-refactoring-design.md`

## Global Constraints

- 동작 변경은 `"7/10"` → 값 없음 하나뿐이다. 프롬프트·보정 규칙·경고 문구는 바꾸지 않는다.
- Spotless는 import 순서·파일 끝 공백만 다룬다. 전체 재포맷 금지.
- 주석은 한국어 `//` 인라인만. Javadoc·블록 주석 금지.
- 커밋 author `narafu <narafu@kakao.com>`. push 금지.
- Gradle 앞에 `JAVA_HOME=$(/usr/libexec/java_home -v 25)`를 붙인다.

## Review Focus

1. `"$1,234.56"`, `"-17.61"`, `"9.52%"` 같은 정상 값이 새 규칙에 걸려 사라지지 않는가 → Task 1 Step 1
2. `"7 / 10"`처럼 공백이 섞인 분수도 값 없음인가 → Task 1 Step 1
3. 날짜 행이 진짜 금액 행보다 앞에 있어도 금액 행을 고르는가 → Task 1 Step 2
4. 날짜만 있고 금액이 없으면 주문이 전송되지 않고 검증에서 막히는가 → Task 1 Step 2
5. main 직접 push에서도 Spotless가 도는가(지금 배포 워크플로는 `test`만 실행) → Task 2 Step 4

---

### Task 1: 날짜·분수 문자열을 금액으로 읽지 않는다

**Files:**
- Modify: `src/main/java/com/fida/adapter/out/ocr/CommaBigDecimalDeserializer.java`
- Create: `src/test/resources/ocr/cycle-start-date-row.json`, `src/test/resources/ocr/cycle-start-date-only.json`
- Test: `CommaBigDecimalDeserializerTest.java`, `OcrResultReconcilerTest.java` (둘 다 `src/test/java/com/fida/adapter/out/ocr/`)

**Interfaces:** 공개 시그니처 변경 없음.

- [ ] **Step 1: 디시리얼라이저 실패 테스트 추가**
  - `returnsNull`의 `@ValueSource`에 `"\"7/10\""`, `"\"7 / 10\""`, `"\"1/4일\""`을 더한다.
  - `parsesNumbers`의 `@CsvSource`에 `"\"-17.61\"|-17.61"`, `"\"9.52%\"|9.52"`, `"\"$11,783.18\"|11783.18"`을 더한다.

- [ ] **Step 2: 보정기 회귀 테스트 추가**

  두 픽스처는 `capital-row-fallback.json`을 복사하고 `capital_rows`만 바꾼다(`current_cycle_start`는 null 그대로).
  - `cycle-start-date-row`: `[{"label":"현사이클시작","value":"7/10"},{"label":"현사이클 시작 $","value":11783.18}]`
  - `cycle-start-date-only`: `[{"label":"현사이클시작","value":"7/10"}]`

```java
// 운영 사례(2026-08-14): 요약줄 "현사이클시작 | 7/10"이 710으로 읽혀 현사이클 시작 값으로 기록됨
@Test
@DisplayName("날짜 행이 앞에 있어도 현사이클 시작 금액 행을 고른다")
void reconcile_skips_date_row_for_cycle_start() {
    assertThat(reconcile("cycle-start-date-row").order().currentCycleStart()).isEqualByComparingTo("11783.18");
}

@Test
@DisplayName("현사이클 시작이 날짜뿐이면 값 없음으로 두어 전송 전 검증에서 막는다")
void reconcile_date_only_cycle_start_is_not_submittable() {
    var order = reconcile("cycle-start-date-only").order();

    assertThat(order.currentCycleStart()).isNull();
    assertThatThrownBy(order::requireSubmittable).isInstanceOf(OcrValidationException.class)
            .hasMessageContaining("currentCycleStart");
}
```

- [ ] **Step 3: 실패 확인**

Run: `bash gradlew test --tests "*CommaBigDecimalDeserializerTest" --tests "*OcrResultReconcilerTest"`
Expected: `7/10` 계열 3건과 보정기 2건 FAIL(710 또는 104), 정상 금액 3건은 PASS

- [ ] **Step 4: 구현**

숫자가 아닌 문자를 지우기 전에 원문에 `/`가 있으면 null을 돌려준다. 이유(날짜·분수, 운영 사례 날짜)를 주석 한 줄로 남긴다.

- [ ] **Step 5: 통과 확인** — Step 3 명령. Expected: 모두 PASS

- [ ] **Step 6: 커밋** — `fix(ocr): 날짜·분수 문자열을 금액으로 읽지 않는다`

### Task 2: import 순서·공백을 Spotless로 검사한다

**Files:**
- Modify: `gradle/libs.versions.toml`, `build.gradle.kts`, `.github/workflows/server-deploy.yml:37`
- Modify: `spotlessApply`가 고치는 Java 파일(시험 결과 14개, import 순서와 파일 끝 개행뿐)

**Interfaces:** Produces: `gradlew check`가 `spotlessCheck`를 포함한다.

- [ ] **Step 1: 플러그인 추가**

`libs.versions.toml`에 version `spotless = "8.12.0"`과 plugin `com.diffplug.spotless`를 넣고 `build.gradle.kts`에 적용한다.

```kotlin
// import 순서·공백만 맞춘다 — 전체 재포맷은 하지 않는다
spotless {
    java {
        importOrder("", "javax|java", "\\#")
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}
```

- [ ] **Step 2: 실패 확인** — `bash gradlew spotlessCheck`. Expected: format violations로 FAIL

- [ ] **Step 3: 적용** — `bash gradlew spotlessApply` 뒤 `git diff`로 import 줄과 파일 끝 개행만 바뀌었는지 확인한다.

- [ ] **Step 4: 배포 워크플로에서도 검사** — `server-deploy.yml`의 `bash gradlew test`를 `bash gradlew check`로 바꾼다. PR용 `ci.yml`은 `build`가 이미 `check`를 포함하므로 그대로 둔다.

- [ ] **Step 5: 통과 확인** — `bash gradlew check`. Expected: BUILD SUCCESSFUL

- [ ] **Step 6: 커밋** — `build: Spotless로 import 순서와 공백을 검사한다`

### Task 3: ArchUnit 규칙을 보강하고 규약을 문서에 적는다

**Files:**
- Modify: `src/test/java/com/fida/architecture/HexagonalArchitectureTest.java`
- Modify: `CLAUDE.md`, `src/main/java/com/fida/adapter/CLAUDE.md`

**Interfaces:** Produces: `CLAUDE.md`의 "코드 규약" 절. 이후 덩어리는 이 절을 기준으로 삼는다.

- [ ] **Step 1: 검사 대상에서 테스트 클래스 제외** — `new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())`

- [ ] **Step 2: 규칙 두 개 추가**

```java
@Test
@DisplayName("도메인은 JDK와 도메인 자신에만 의존한다")
void domain_must_depend_only_on_jdk_and_itself() {
    classes().that().resideInAPackage("com.fida.domain..")
            .should().onlyDependOnClassesThat().resideInAnyPackage("com.fida.domain..", "java..")
            .check(classes);
}

@Test
@DisplayName("아웃바운드 어댑터는 application 서비스에 의존하지 않는다")
void outbound_adapters_must_not_depend_on_application_services() {
    noClasses().that().resideInAPackage("com.fida.adapter.out..")
            .should().dependOnClassesThat().resideInAPackage("com.fida.application.service..")
            .check(classes);
}
```

  첫 규칙이 기존 `domain_must_not_depend_on_outer_layers`를 포함하므로 기존 규칙은 지운다.

- [ ] **Step 3: 규칙이 실제로 잡는지 확인** — `ParsedOrder`에 `@lombok.extern.slf4j.Slf4j`를, `KistaAdapter`에 `TradingRecordService` 타입 필드를 잠깐 넣어 각각 FAIL을 본 뒤 되돌린다.

Run: `bash gradlew test --tests "*HexagonalArchitectureTest"`
Expected: 넣었을 때 두 규칙 FAIL, 되돌린 뒤 모두 PASS, `git diff src/main`은 빈 출력

- [ ] **Step 4: 문서**
  - `CLAUDE.md`에 "코드 규약" 절을 만들어 스펙의 규약 표를 옮긴다. 아직 지키지 못하는 항목에는 적용할 덩어리를 적는다: 포트 위치 1, 인바운드→아웃바운드 포트 금지와 실패 알림 위치 2, `@Value`·`ReflectionTestUtils` 금지 3·4.
  - 기존 `@Value` non-final 규칙에는 "4단계까지 남은 필드에만 적용"을 덧붙인다. 실패 알림 규칙은 2단계 전까지 그대로 둔다.
  - Commands에 `bash gradlew spotlessApply`를 더한다.
  - `adapter/CLAUDE.md`의 옵셔널 어댑터 행을 "`application.yml`에 `url: ${VAR:}`, 빈 값이면 어댑터가 호출을 생략(`HeartbeatAdapter`)"으로 고친다.

- [ ] **Step 5: 전체 확인** — `bash gradlew check`와 `(cd playwright-server && npm test)`를 동시에 돌린다. Expected: 둘 다 성공

- [ ] **Step 6: 커밋** — `test(arch): 아키텍처 규칙을 보강하고 코드 규약을 문서화한다`

## 마무리

브랜치 `refactor/0-conventions`(시작점 `docs/refactoring-design`) 전체를 별도 검토자가 한 번 본다. 지적을 반영하고 로컬 main에 병합한다. push는 사용자가 요청할 때 한다.
