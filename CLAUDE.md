# CLAUDE.md

## 코드 철학

- 반복 코드보다 재사용성·가독성·최신 문법을 우선
- 디자인 패턴, 객체지향, SOLID 원칙 준수. Hexagonal Architecture, EDD, DDD, CQRS, TDA 설계 지향
- 코드 철학에 맞지 않는 코드나 개념적으로 어색한 위치의 클래스를 발견하면 개선을 제안할 것

## RESTful 설계 원칙

- URI는 명사·복수형, 메서드는 GET/POST/PUT/PATCH/DELETE 의미대로, 오류는 400·404·409, 처리할 수 없는 데이터(OCR 결과 검증 실패)는 422, 외부 서비스 오류는 503
- 도메인 객체 직접 반환 금지 — 전용 Response DTO(`from()` 팩토리). 201 응답은 `Location` 헤더 포함

## 주석 규칙

- 신규 코드에는 주석을 함께 작성. 필드는 `// 역할 한 줄`, 비즈니스 로직 블록 직전에 단계 설명 한 줄
- Javadoc·블록 주석 금지 — `//` 인라인만 사용

## 코드 규약

리팩토링 설계(`docs/superpowers/specs/2026-12-22-modular-refactoring-design.md`)에서 정했다. "적용"이 단계인 항목은 그 단계 전까지 기존 코드가 어길 수 있다 — 새 코드는 지금부터 따른다.

| 항목 | 규약 | 적용 |
|---|---|---|
| 포트 위치 | `application/port/input`(UseCase), `application/port/output`(`*Port`). 구현이 하나여도 외부 시스템 경계라 유지(kista-api와 다른 점) | 적용됨 |
| 규칙의 위치 | 도메인 값만으로 판정되는 규칙은 도메인 메서드로. 같은 판정을 두 곳에 쓰지 않는다 | 적용됨 |
| 예외 | 외부 오류는 그 어댑터가 도메인 예외(`domain/exception`)로 바꾼다. 서비스는 외부 라이브러리 예외를 모른다 | 적용됨 |
| 실패 알림 | application 한 곳에서만. 인바운드 어댑터는 아웃바운드 포트를 쓰지 않는다 | 적용됨 |
| 설정값 | 어댑터 패키지의 `@ConfigurationProperties` record, 필수값은 `@Validated` + `@NotBlank`. `@Value` 필드 금지. 비밀값이 있으면 `toString()`에서 가린다. `application.yml`은 `${VAR:}`로 빈 기본값을 준다 — 없으면 변수가 빠졌을 때 `${VAR}` 글자가 값이 되어 검증을 통과한다 | 적용됨 |
| 테스트 | 생성자로 값을 넣는다. `ReflectionTestUtils`로 값을 넣지 않는다(배선 확인용 읽기는 예외) | 적용됨 |
| 공개 범위 | 어댑터 패키지 안에서만 쓰는 클래스는 package-private(아웃바운드는 ArchUnit이 검사) | 아웃바운드 적용됨 |
| 클래스 배치 | 상수 → 필드 → 공개 메서드 → 비공개 메서드 → 중첩 타입 | 단계별 |
| 로그 | `log.error`는 예외를 마지막 인자로, `log.warn`은 메시지만. 데이터를 포맷 문자열로 쓰지 않는다 | 단계별 |
| import·공백 | Spotless가 검사(`check`에 포함, 어긋나면 배포도 멈춘다). 전체 재포맷은 하지 않는다 | 적용됨 |

## Commands

Java 25 툴체인·Gradle 9.9 래퍼. JDK 25로 실행한다(기본 JDK가 다르면 앞에 `JAVA_HOME=$(/usr/libexec/java_home -v 25)`).

```bash
bash gradlew build                                                            # 컴파일 + 테스트 + Spotless 검사 + JAR
bash gradlew test --tests "com.fida.architecture.HexagonalArchitectureTest"   # 아키텍처 규칙만
bash gradlew spotlessApply                                                    # import 순서·공백 자동 정리
bash gradlew bootRun                                                          # 로컬 실행 — local 프로필·.env·localhost:3000 사이드카, 스케줄러 꺼짐
curl -X POST http://localhost:7070/api/fida/orders                            # 로컬 전체 실행 — .env의 텔레그램·KISTA로 실제 전송된다
scripts/rerun.sh                                                              # 운영 수동 재실행(확인 후 실행)
OCR_REPLAY_DIR=... GEMINI_API_KEY=... bash gradlew ocrReplay -i               # 보관 이미지 재생 비교 (src/replay, 수동 실행)
```

## Architecture

Hexagonal Architecture — ArchUnit 테스트로 의존성 방향(`adapter → application(port 경유) → domain`) 강제. ArchUnit은 Java 25 클래스 파일(major 69)을 읽는 버전(현재 1.5.1)이어야 한다 — 1.3.0은 클래스를 못 읽어 검사 대상이 빈다. `src/test/resources/archunit.properties`의 `failOnEmptyShould=true`로 대상이 빈 규칙은 실패하게 해 두었다(조용히 통과하지 않게).

```
domain/model/         ← 외부 의존성 0 (Spring 어노테이션 금지), record 사용
application/port/     ← input(UseCase) / output(외부 연동 *Port, 포트 결과 타입 OcrReading·KistaSendResult). 알림은 TradeReportPort(매매 보고)·OperationsAlertPort(실패·경고)로 나뉜다
application/service/  ← TradingRunService(UseCase: 동시 실행 차단·실패 알림·heartbeat), TradingPipeline(단계 순서·재시도 범위). adapter 직접 참조 금지
adapter/in/           ← schedule(FandingScheduler), web(FidaOrderController 등)
adapter/out/          ← scraper, ocr, notify, kista, heartbeat (서로 직접 의존 금지 — 포트 경유)
config/              ← 인프라 빈 설정 (어댑터 전용 유틸은 그 어댑터 패키지에 둔다)
playwright-server/    ← Node.js 사이드카 (Java로 이식 금지)
```

어댑터 규칙·OCR 보정 이유: `src/main/java/com/fida/adapter/CLAUDE.md`. 로컬 실행: `README.md`. 배포·서버 운영: `deploy/server/README.md`. 환경변수: `.env.example`.

## Key Constraints

- 서버 포트 **7070** (KISTA가 8080 사용). Dockerfile `EXPOSE`, compose healthcheck도 7070
- 주문 API(`/api/**`)는 loopback 요청만 받는다(`LoopbackOnlyConfig`). 운영에서 여는 엔드포인트는 `/actuator/health`뿐이고 swagger·metrics는 `local` 프로필 전용이다
- DB 없음 (JPA/DataSource 추가 금지), HTTP는 RestClient 전용 (RestTemplate·WebClient 금지 — RestTemplate은 Spring Framework 7.1에서 제거 예정). 빈은 `RestClientConfig`의 `restClient`(공용, read 120s)·`scraperRestClient`(스크래핑, read 180s)·`webhookRestClient`(예비 웹훅, connect·read 10s)이고 필드명으로 골라 주입
- 스케줄 화~토 07:00 KST (`cron = "0 0 7 * * TUE-SAT"`, 변경 금지). 정식 실행 경로는 OCI 상시 서버의 `FandingScheduler`
- KISTA 전송 실패도 실행 실패다 — `KistaException`으로 전파해 07:20 재시도를 탄다 (삼키면 재시도가 돌지 않아 그날 주문이 빠진다, 2026-12 수정). OCR 결과 검증 실패(`OcrValidationException`)는 OCR 직후 매매 알림·KISTA 전송을 모두 막고(일부만 반영된 상태를 남기지 않음), KISTA 실패와 구분하되 똑같이 재시도를 탄다
- 실패 알림은 `TradingRunService` 한 곳에서만 보낸다(스케줄·재시도·수동 공통). 스케줄러·웹·파이프라인 단계·어댑터에 실패 알림을 추가하지 않는다. OCR 판독 경고도 어댑터가 보내지 않고 `OcrReading`으로 돌려주면 `TradingPipeline`이 검증을 통과한 결과에만 한 알림으로 묶어 보낸다(ArchUnit이 알림 포트를 쓰는 어댑터를 막는다)
- 도메인 예외는 `sealed FidaException` 아래에 둔다. 새 실패 종류를 더하면 `GlobalExceptionHandler`의 switch가 컴파일되지 않으니 상태 코드를 함께 정한다
- 실행 하나의 로그 줄에는 `[run=<id 8자리> <경로>]`가 붙는다(`TradingRunService`가 실행 자리를 잡은 뒤 MDC에 넣고 실패·알림 로그까지 붙인 뒤 지운다, `logging.pattern.correlation`). 경로는 MANUAL·SCHEDULED·SCHEDULED_RETRY. 실행 밖의 줄에는 표시가 없다
- 실행은 한 번에 하나다: 진행 중에 또 실행하면 수동은 409(텔레그램 알림 없음), 07:00 실행은 실패로 알리고 07:20 재시도. 07:20 재시도는 그날의 마지막 자동 실행이라 거절하지 않고 앞 실행이 끝나기를 기다린다(최대 5분 — 배포 금지 창 07:45 안에 끝나도록). 겹치면 매매 알림이 중복되고 재시도 상태를 서로 덮어쓴다
- Gemini 모델 `gemini-3.8-flash` (2026-12-13 보관 이미지 21건 재생 비교로 선택, `fable-review/findings/06`). 바꾸려면 같은 재생 비교를 다시 돌린 뒤
- 기록은 텔레그램 매매 알림과 KISTA 두 곳뿐이다 (Google Sheets는 2026-12-19 사용자 결정으로 제거 — 되살리지 않는다). `ALERT_WEBHOOK_URL`을 넣으면 같은 알림을 예비 Discord 웹훅에도 보낸다(텔레그램 계정 잠김 2027-01-01) — 기록이 아니라 알림 사본이고, 한 곳이라도 받으면 알림 성공이다
- Spring Boot 4.2 + springdoc 3.x 조합 유지 — springdoc 메이저는 Boot 메이저와 맞춘다(2.x는 Boot 3 전용). Jackson 3(`tools.jackson`), 직접 만드는 매퍼는 `JsonMapper.builderWithJackson2Defaults()`로 기존 파싱 동작 유지
- HTTP 어댑터 테스트는 RestClient를 Mockito로 스텁하지 않고 `MockRestServiceServer.bindTo(RestClient.builder())`로 실제 요청(URL·헤더·JSON)과 응답·오류 상태를 검증
- 서브에이전트가 Java import를 고치며 BOM을 넣어 `compileJava`가 깨진 사례가 있다. 일괄 제거: `grep -rl $'\xef\xbb\xbf' src --include="*.java" | while read f; do sed -i '' '1s/^\xef\xbb\xbf//' "$f"; done`
- 커밋 전 author 확인: `narafu <narafu@kakao.com>`
