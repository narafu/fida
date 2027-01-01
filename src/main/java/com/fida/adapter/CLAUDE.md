# Adapter Layer

의존성 방향: `adapter → (Port 경유) → application`. application 구현체 직접 참조 금지.

## 함께 수정할 파일

| 수정 파일 | 함께 수정 필요 |
|-----------|---------------|
| `domain/model` 필드 | 관련 Port, `TradingPipeline`, 연관 Adapter |
| `ParsedOrder` 필드 | `OcrResultReconciler` 보정 로직 |
| `TradingRecord` 필드 | `TelegramMessages` 메시지 포맷, `FidaOrderRequest` |
| 새 환경변수 | `.env.example` (변수마다 주석 한 줄), 필수면 `*Properties`에 `@NotBlank`와 `RequiredEnvironmentTest` |
| 옵셔널 아웃바운드 어댑터 | `application.yml`에 `url: ${VAR:}`, 빈 값이면 어댑터가 호출을 생략(`HeartbeatAdapter`) |

## 아웃바운드 OCR

- 구조: `GeminiClient`(HTTP 1회·오류 분류, 프롬프트는 `resources/ocr/gemini-prompt.txt`) / `GeminiResponseParser`(텍스트→DTO) / `OcrResultReconciler`(순수 보정·경고) / `GeminiVisionAdapter`(3회 재시도, 최종 결과와 그 경고를 `OcrReading`으로 반환 — 알림 포트는 쓰지 않는다)
- 다시 요청하면 회복될 수 있는 실패만 `RetryableOcrException`으로 던진다(JSON 형식·표 구조 오류는 즉시, 하위 타입 `GeminiUnavailableException`(500·502·503·504)은 60초 뒤 재요청 — 시도는 모두 합쳐 3회, 다 쓰면 마지막 상태 코드로 실패. 그 밖의 5xx는 즉시 실패). 그 밖의 `OcrException`은 재시도 없이 실패
- 판독 결과가 `ParsedOrder.findDefect()`에 걸리면(보유 0+매도, 현사이클 시작·실현손익 없음, 가격·수량을 못 읽은 행, 보유가 있는데 평단 없음) 같은 3회 안에서 바로 다시 요청한다. 다시 읽은 결과가 검증을 통과해도 앞 판독에서 읽은 값(금액, 보유 수량, 주문 행)이 사라지거나 달라졌으면 쓰지 않는다(`ParsedOrder.contradicts()`). 앞 판독이 보유 누락으로 의심됐으면 다시 읽은 보유 0도 쓰지 않는다(평단·잔금이 함께 사라져 모순이 안 보일 수 있다). 3회를 다 쓰면 값을 놓친 마지막 판독을 돌려주고 차단은 `TradingPipeline`의 `requireSubmittable()`이 한다 — 재요청과 차단이 같은 판정을 쓴다. 재요청이 429·4xx 등 재시도 대상이 아닌 오류로 끝나면 그 오류가 실패 사유가 되고 놓친 값은 로그에만 남는다. 현사이클 시작이 추정치와 크게 어긋난 것은 다시 물어도 거의 같은 값이라 재요청하지 않는다
- 프롬프트는 `prompt_is_unchanged` 테스트가 해시로 고정한다. 바꾸려면 보관 이미지 재생 비교(`src/replay`의 `OcrReplayRunner`, `bash gradlew ocrReplay`)를 먼저 돌리고 해시를 갱신한다
- HTTP 429·`RESOURCE_EXHAUSTED`는 `OcrException("Gemini API 한도 초과 (429)")`로 분류(유료 키: 분당·지출 한도나 선불 잔액 소진) — 일반 통신 오류로 뭉개지 않는다. 그 밖의 4xx는 재시도 없이 `Gemini 요청 거부: {상태} {본문 앞 200자}`로 실패한다. 본문은 자르기 전에 설정된 API 키와 `api_key:` 값을 가린다(429 로그도 같다)
- Gemini 오류 응답(4xx·5xx·표준이 아닌 상태 코드)은 원래 예외를 cause로 붙이지 않는다. 5xx·표준이 아닌 코드는 상태 숫자만 메시지에 두고, 본문은 키를 가려 WARN 로그에 앞 200자만 남긴다. 응답을 받지 못한 통신 오류만 원래 예외를 붙인다
- 매수·매도: `order_tables`의 헤더 라벨("매수가"/"매도가")로만 방향 결정 — 위치 기반 판단이 매도 3행을 buy로 넣은 사례(2026-11-26). 매수·매도 테이블이 각 1개가 아니면 재요청, 3회 모두 실패하면 OcrException(잘못된 방향 주문 전송 차단)
- 보유수량은 `holding_qty`·`cumulative_qty` 두 후보로만 결정 (`resolveHoldings()`). 소수 값은 금액 오독으로 보고 제외 + 경고. 둘 다 없으면 0으로 기록하되 실제 0과 구분되도록 경고. 보유가 0인데 주식에 들어간 돈(`현사이클 시작 + 현사이클 실현수익 − 잔금`)이 평단의 절반을 넘으면 수량을 놓친 것으로 보고 재요청하고, 3회 모두 그러면 전송을 막는다. 평단을 모르면 현사이클 시작의 1%를 기준으로 하고, 이 돈을 계산할 수 없으면 평단이 있는 것만으로 막는다(실제 보유 0인 2026-09-21 표는 평단이 비어 있었다). 보유분이 있던 보관 응답 18건에서 이 돈과 `보유 × 평단`의 차이는 현사이클 시작의 0.001% 안이었다
- OCR 경고는 `TradingPipeline`이 검증(`requireSubmittable()`)을 통과한 결과에만 한 알림(`notifyOcrWarnings`)으로 묶어 보낸다. 막히는 날은 실패 알림 한 건으로 사유를 알리고 나머지는 로그에만 남긴다
- 보유가 있는데 평단이 없거나 0 이하, 또는 현사이클 실현손익이 null이면 `ParsedOrder.requireSubmittable()`이 차단한다. 실현손익 null을 0으로 대체하지 않는다 — 545.20을 null로 읽어 0으로 전송된 사례(75041e0). 0.00이 찍힌 표는 확인했지만(0e441ee) 사이클 첫날 칸이 비는지는 미확인이라, 정상 표가 여기서 막히면 이 규칙부터 의심한다
- `current_cycle_start`는 "현사이클 시작"이다 — "잔금"과 혼동 금지
- 현사이클 시작이 추정치(잔금+보유평가액, 잔금이 없으면 시즌 시작원금)의 5배 초과·1/5 미만이면 `OcrValidationException`으로 전송을 막는다(2026-12-23 결정). KISTA는 처음 저장된 값이 남아 틀린 금액을 나중에 고쳐 보낼 수 없다. 보유 수량·평단을 못 읽었거나 두 수량이 크게 모순돼 추정치를 믿을 수 없으면, 추정치나 시즌 시작원금의 1/5 미만이거나 두 기준 모두에서 5배를 넘을 때 막고, 한쪽에서만 5배를 넘으면 경고만. 보유가 있는데 평단이 없는 경우는 여기서 경고로 끝나도 위 `requireSubmittable()` 규칙이 따로 막는다. 믿고 비교할 금액이 하나도 없으면 "금액을 검증하지 못함" 경고
- 프롬프트는 화면 위치가 아닌 라벨 텍스트 기준 — 레이아웃이 바뀌면 위치 힌트가 엉뚱한 행(하단 "누적실현수익")을 가리킨다
- JSON 모드(`responseMimeType=application/json`)를 쓰지만 코드펜스·한글 후처리는 방어적으로 유지

## 스케줄

- 07:00 실패(OCR 결과 검증, 매매 알림·KISTA 전송 중 하나라도) 시 `TaskScheduler`로 20분 뒤 1회만 재시도(재시도 실패는 알림만). 예약은 메모리상이라 대기 중 재기동·배포 시 유실된다 — 배포 금지 창(화~토 06:55~07:45 KST)이 유일한 보호
- 재시도 범위: 07:20은 `TradingPipeline.retryFailedSteps()`로 같은 날 마지막 실행 결과를 보고 정한다. 마지막 실행이 성공했으면(예: 07:00 실패 → 07:10 수동 실행 성공) 아무 단계도 돌리지 않고 로그만 남긴 채 정상 종료한다(heartbeat는 전송). OCR 검증까지 통과한 뒤 매매 알림·KISTA 중 하나만 실패했으면 같은 `TradingRecord`로 그 단계만 다시 실행한다. 스크래핑·지난 글·OCR·검증 단계에서 실패했거나 상태가 다른 날 것이면 전체를 다시 실행한다. 이유: 매매 알림 중복, Gemini 재호출, OCR 재판독으로 값이 달라져 매매 알림과 KISTA가 어긋나는 것을 막는다. `process()`(수동 트리거 포함)는 시작할 때 이전 상태를 비우고 항상 전체를 실행한다. 상태는 메모리상이라 재기동하면 전체 재실행으로 돌아간다
- 지난 글은 실패다: 07:00에 새 글이 아직 없으면 스크래퍼는 직전 글을 돌려준다. `TradingPipeline`이 OCR 전에 `ScrapedPost.requireNotOlderThan(실행일)`을 불러 `postDate`(제목 M/D = 그 글이 다루는 거래일)가 실행일(KST, `ClockConfig`)보다 이르면 `StalePostException`(`FidaException` 하위, `ScraperException`과 별개 — 스크래퍼 장애가 아니다)으로 실패시켜 07:20 재시도를 탄다. 날짜를 아예 모르는 글(제목·`postDate` 모두 없음)도 오늘로 대신하지 않고 `ScraperException`으로 실패한다. 제목 날짜는 실행일과 같거나 뒤다(토요일 실행은 다음 월요일 글 — `findings/05` 게시글 5건의 제목 날짜로 추정, 휴장일 미확인) — 같은 날짜를 요구하도록 좁히지 않는다
- 제목 M/D의 연도는 작년·올해·내년 중 실행일과 가장 가까운 날로 정한다(`PostDateResolver`) — 2026-12-31 실행의 "1/4" 글이 다음 해로 해석되도록
- 재실행이 안전한 근거: KISTA가 `(releaseDate, ticker)` 유니크로 멱등(같은 내용 200, 다르면 409 — 중복 주문 없음)
- KISTA 409는 실패가 아니다: `KistaAdapter`가 `HttpClientErrorException.Conflict`만 골라 `KistaSendResult.AlreadyStored`로 바꾸고 경고 알림만 보낸다(KISTA엔 처음 값이 남아 이번 매매 알림 값과 다를 수 있음). 실패로 두면 07:00 KISTA 성공 뒤 전체 재실행(수동 호출·재기동 후 재시도)이 매번 409로 실패한다. 다른 4xx는 그대로 실패
