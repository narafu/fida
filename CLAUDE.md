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

## Commands

Java 25 툴체인·Gradle 9.9 래퍼. JDK 25로 실행한다(기본 JDK가 다르면 앞에 `JAVA_HOME=$(/usr/libexec/java_home -v 25)`).

```bash
bash gradlew build                                                            # 컴파일 + 테스트 + JAR
bash gradlew test --tests "com.fida.architecture.HexagonalArchitectureTest"   # 아키텍처 규칙만
bash gradlew bootRun --args='--spring.profiles.active=local'                  # 로컬 실행
curl -X POST http://localhost:7070/api/fida/orders                            # 전체 파이프라인 수동 트리거
```

## Architecture

Hexagonal Architecture — ArchUnit 테스트로 의존성 방향(`adapter → application(port 경유) → domain`) 강제. ArchUnit은 Java 25 클래스 파일(major 69)을 읽는 버전(현재 1.5.1)이어야 한다 — 1.3.0은 클래스를 못 읽어 검사 대상이 빈다. `src/test/resources/archunit.properties`의 `failOnEmptyShould=true`로 대상이 빈 규칙은 실패하게 해 두었다(조용히 통과하지 않게).

```
domain/model/         ← 외부 의존성 0 (Spring 어노테이션 금지), record 사용
domain/port/in|out/   ← UseCase / 외부 연동 포트
application/service/  ← UseCase 구현체 (@Service만 허용, adapter 직접 참조 금지)
adapter/in/           ← schedule(FandingScheduler), web(FidaOrderController 등)
adapter/out/          ← scraper, ocr, sheets, notify, kista, heartbeat (서로 직접 의존 금지 — 포트 경유)
config/              ← 인프라 빈 설정 (어댑터 전용 유틸은 그 어댑터 패키지에 둔다)
playwright-server/    ← Node.js 사이드카 (Java로 이식 금지)
```

어댑터 규칙·OCR 보정 이유: `src/main/java/com/fida/adapter/CLAUDE.md`. 배포·서버 운영: `deploy/server/README.md`. 환경변수: `.env.example`.

## Key Constraints

- 서버 포트 **7070** (KISTA가 8080 사용). Dockerfile `EXPOSE`, compose healthcheck도 7070
- DB 없음 (JPA/DataSource 추가 금지), HTTP는 RestClient 전용 (RestTemplate·WebClient 금지 — RestTemplate은 Spring Framework 7.1에서 제거 예정). 빈은 `RestClientConfig`의 `restClient`(공용, read 120s)·`scraperRestClient`(스크래핑, read 180s)이고 필드명으로 골라 주입
- 스케줄 화~토 07:00 KST (`cron = "0 0 7 * * TUE-SAT"`, 변경 금지). 정식 실행 경로는 OCI 상시 서버의 `FandingScheduler`
- KISTA 전송 실패도 실행 실패다 — `KistaException`으로 전파해 07:20 재시도를 탄다 (삼키면 재시도가 돌지 않아 그날 주문이 빠진다, 2026-12 수정). OCR 결과 검증 실패(`OcrValidationException`)는 OCR 직후 시트·매매 알림·KISTA 전송을 모두 막고(일부만 반영된 상태를 남기지 않음), KISTA 실패와 구분하되 똑같이 재시도를 탄다
- 실패 알림은 호출 최상위 한 곳에서만 보낸다: 스케줄 실행은 `FandingScheduler`, 수동 트리거는 `GlobalExceptionHandler`. 서비스·어댑터에 단계별 실패 알림을 추가하지 않는다
- Gemini 모델 `gemini-3.8-flash` (2026-12-13 보관 이미지 21건 재생 비교로 선택, `fable-review/findings/06`). 바꾸려면 같은 재생 비교를 다시 돌린 뒤
- Google Sheets 셀 범위 고정: `A1, C2:D4, C5:D7, A8, C8, D8`. **A8 = "현사이클 시작"**(`current_cycle_start`) — "잔금"과 혼동 금지
- Spring Boot 4.2 + springdoc 3.x 조합 유지 — springdoc 메이저는 Boot 메이저와 맞춘다(2.x는 Boot 3 전용). Jackson 3(`tools.jackson`), 직접 만드는 매퍼는 `JsonMapper.builderWithJackson2Defaults()`로 기존 파싱 동작 유지
- Lombok `@Value` 설정 필드는 **non-final** — `final`+`@Value`는 CI에서 `No qualifying bean of type 'String'`. 테스트에서는 `ReflectionTestUtils.setField`로 값 주입
- HTTP 어댑터 테스트는 RestClient를 Mockito로 스텁하지 않고 `MockRestServiceServer.bindTo(RestClient.builder())`로 실제 요청(URL·헤더·JSON)과 응답·오류 상태를 검증
- 서브에이전트가 Java import를 고치며 BOM을 넣어 `compileJava`가 깨진 사례가 있다. 일괄 제거: `grep -rl $'\xef\xbb\xbf' src --include="*.java" | while read f; do sed -i '' '1s/^\xef\xbb\xbf//' "$f"; done`
- 커밋 전 author 확인: `narafu <narafu@kakao.com>`
