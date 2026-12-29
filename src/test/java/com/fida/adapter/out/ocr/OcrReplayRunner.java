package com.fida.adapter.out.ocr;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fida.adapter.out.ocr.GeminiResponseParser.GeminiOrderResult;
import com.fida.adapter.out.ocr.GeminiResponseParser.LabeledValue;
import com.fida.adapter.out.ocr.GeminiResponseParser.OrderTable;
import com.fida.domain.exception.OcrException;
import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.model.OrderItem;
import com.fida.domain.model.ParsedOrder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

// 03 태스크 4: 보관 이미지(ocr-archive)로 프롬프트·모델 조합을 다시 돌려 최종 ParsedOrder를 비교하는 수동 실행 도구
// 실행 예: OCR_REPLAY_DIR=~/fida-ocr-replay/ocr-archive GEMINI_API_KEY=... \
//          bash gradlew test --tests "com.fida.adapter.out.ocr.OcrReplayRunner" -i
// PaddleOCR 비교: tools/ocr-replay-paddle/README.md (키 없이 OCR_REPLAY_COMBOS=current-high,paddle OCR_REPLAY_REFERENCE=current-high)
// OCR_REPLAY_DIR이 없으면 건너뛰므로 CI·일반 테스트에는 영향 없다. 결과는 OCR_REPLAY_OUT(기본 build/ocr-replay, git 제외)
// Gemini 응답은 OUT/responses/에 캐시해 한도로 멈춰도 다음 실행이 이어 간다. 보관 이미지·결과를 git에 올리지 않는다
// paddle 조합은 호출하지 않고 tools/ocr-replay-paddle/paddle_replay.py가 만든 응답만 읽는다(같은 JSON 형식, 같은 Parser·Reconciler)
@Tag("ocr-replay")
@EnabledIfEnvironmentVariable(named = "OCR_REPLAY_DIR", matches = ".+")
@DisplayName("OCR 재생 비교 (수동 실행)")
class OcrReplayRunner {

    private static final String ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final JsonMapper MAPPER = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
    // 비교하는 최종 ParsedOrder 필드 (KISTA 전송 입력과 같은 범위)
    private static final List<String> FIELDS =
            List.of("buy", "sell", "currentCycleStart", "realizedPnl", "avgPrice", "holdings");

    // PaddleOCR 조합의 모델 이름 — paddle_replay.py가 responses/<사례>/paddle--paddleocr.txt로 쓴다
    static final String PADDLE_MODEL = "paddleocr";

    // 프롬프트·응답 형식 3종(현행, 현행+responseJsonSchema, 행 전용+responseJsonSchema)과 로컬 OCR(PaddleOCR, 호출 없음)
    enum Mode { CURRENT, SCHEMA, ROWS, PADDLE }

    // 비교 조합 하나 — id는 캐시 파일 이름과 보고서 열 이름
    record Combo(String id, String model, Mode mode) {}

    // 보관 실행 1건 — 같은 이미지를 다시 돌린 수동 실행은 첫 건만 남긴다
    record Case(String key, Path dir, List<byte[]> images) {}

    enum Status { OK, PARSE_FAIL, TABLE_ERROR, API_FAIL, NOT_RUN }

    // 조합 하나의 최종 결과 — fields는 비교용 정규화 문자열
    record Outcome(Status status, Map<String, String> fields, List<String> warnings, boolean submittable, String error) {
        static Outcome fail(Status status, String error) {
            return new Outcome(status, Map.of(), List.of(), false, error);
        }
    }

    // 행 전용 프롬프트 응답 DTO — 직접 필드 없이 라벨 행만 받는다
    @JsonIgnoreProperties(ignoreUnknown = true)
    record RowsResult(@JsonProperty("order_tables") List<OrderTable> orderTables,
                      @JsonProperty("capital_rows") List<LabeledValue> capitalRows,
                      @JsonProperty("performance_rows") List<LabeledValue> performanceRows,
                      @JsonProperty("quantity_rows") List<LabeledValue> quantityRows) {}

    // 429(한도 소진)·키 오류 — 남은 호출을 모두 멈추고 캐시된 결과로 보고서만 만든다
    static class QuotaExhausted extends IOException {
        QuotaExhausted(String message) {
            super(message);
        }
    }

    // 행 전용 프롬프트·스키마는 03 태스크 5 후보(feat/ocr-row-only-schema ddd0d47) GeminiClient 원문 그대로 — 머지될 요청과 같은 것을 비교한다
    static final String ROWS_PROMPT = """
            이 이미지는 주식 매매표입니다. 이미지에 보이는 라벨과 값을 그대로 옮겨 적으세요. 어떤 값을 쓸지는 받는 쪽에서 라벨로 고릅니다.

            [공통 원칙]
            - 매매표 레이아웃은 날짜마다 달라질 수 있음. 화면 위치가 아니라 라벨 텍스트를 기준으로 옮길 것
            - label은 이미지에 보이는 라벨 글자를 그대로 옮김(줄이거나 바꾸지 말 것). 이미지에 없는 행을 만들어 넣지 말 것
            - value는 달러기호($)/콤마(,)를 뺀 숫자, 소수점 유지. 반올림·절삭 금지. 값이 비었거나 "-"이면 null
            - 금액·비율과 개수를 섞지 말 것: "$"가 붙은 금액, "%" 비율은 quantity_rows에 넣지 말 것
            - 라벨에 "누적"이 들어가도 "누적실현수익"·"당일실현"·"총 수익률"은 금액/비율이며 개수(누적개수)가 아님

            [order_tables: 매수·매도 표]
            - 이미지에 "Limit Vwap" 블록이 여러 개 있음. 블록마다 order_tables 원소 하나를 위에서부터 순서대로 입력
            - header: 그 블록 안 가격 열 제목 텍스트를 보이는 그대로 옮김(예: "매수가", "매도가"). 매수/매도 여부는 위치나 값 유무로 추측하지 말고 오직 이 헤더 글자로 판단
            - rows: 그 헤더 바로 아래의 물리적 행을 위에서부터 빠짐없이 입력. 빈 행(가격·수량 모두 "-" 또는 공란)도 생략하지 말고 {"price": null, "qty": null}로 입력
            - 한 블록의 행을 다른 블록 rows에 옮기지 말 것. 매수가 블록이 비어 있고 매도가 블록에만 값이 있으면 매수가 rows는 전부 null, 매도가 rows에 값을 넣음
            - qty는 정수 개수. "남은전부"/"전부"/"ALL"은 "ALL". 가격이나 수량이 "-"이면 null
            - rows에는 반드시 해당 헤더 아래 두 열(가격·개수)만 사용. 종가/평단/실현수익 등 다른 표의 숫자는 절대 포함 금지

            [capital_rows: 자금 행]
            - "현사이클 시작 $"·"잔금 $"·"XXXX 시작원금 $"/"시즌N 시작원금" 등 자금 라벨 행을 표 위치(오른쪽 상단·하단 등)와 무관하게 보이는 그대로 모두 기록. 예: [{"label":"시즌1 시작원금","value":10000.00},{"label":"현사이클 시작","value":11783.18},{"label":"잔금","value":8283.77}]
            - "시작원금" 라벨 행이 없고 상단 안내문에 "원금 N 달러로 ... 시작" 문장이 있으면 {"label":"안내문 시작원금","value":N} 한 행을 추가
            - "현사이클 차수"(예: 31차)는 금액이 아니므로 제외
            - 이미지 맨 위 요약줄·좌측 상단의 "현사이클시작 | N/M"(분수 형태, 금액 아님) 또는 "현사이클시작 | 7/10"(날짜 형태, 금액 아님)은 자금 표와 다른 별개 항목이므로 capital_rows에 절대 포함하지 말 것

            [performance_rows: 성과 행]
            - 종가·평단/보유 평단·당일실현·현사이클 실현수익·시즌N 실현수익·시즌N 실현수익률·연간 실현수익·총 수익률·누적실현수익 등 성과 라벨 행을 보이는 그대로 모두 기록
            - 값이 0.00이어도 그대로 기록(생략 금지), 값이 비어있으면 value는 null. 실현수익은 음수일 수 있음
            - 예: [{"label":"종가","value":65.23},{"label":"평단","value":64.684},{"label":"당일실현","value":null},{"label":"현사이클 실현수익","value":0.00},{"label":"누적실현수익","value":4347.11}]

            [quantity_rows: 개수 행]
            - "현재 보유 개수"/"보유개수"·"누적개수"·"매수개수" 라벨 행을 보이는 그대로 기록. 값이 0이면 0으로 기록
            - 라벨이 이미지에 없으면 그 행을 넣지 말 것(0으로 만들어 넣지 말 것)
            - "N 배수 예시" 섹션에 표시되는 누적개수 등은 무시
            - 매수개수는 음수일 수 있음""";

    static final String ROWS_SCHEMA = """
            {
              "type": "object",
              "properties": {
                "order_tables": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "header": {
                        "type": "string"
                      },
                      "rows": {
                        "type": "array",
                        "items": {
                          "type": "object",
                          "properties": {
                            "price": {
                              "type": [
                                "number",
                                "null"
                              ]
                            },
                            "qty": {
                              "anyOf": [
                                {
                                  "type": "integer"
                                },
                                {
                                  "type": "string",
                                  "enum": [
                                    "ALL"
                                  ]
                                },
                                {
                                  "type": "null"
                                }
                              ]
                            }
                          },
                          "required": [
                            "price",
                            "qty"
                          ]
                        }
                      }
                    },
                    "required": [
                      "header",
                      "rows"
                    ]
                  }
                },
                "capital_rows": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "label": {
                        "type": "string"
                      },
                      "value": {
                        "type": [
                          "number",
                          "null"
                        ]
                      }
                    },
                    "required": [
                      "label",
                      "value"
                    ]
                  }
                },
                "performance_rows": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "label": {
                        "type": "string"
                      },
                      "value": {
                        "type": [
                          "number",
                          "null"
                        ]
                      }
                    },
                    "required": [
                      "label",
                      "value"
                    ]
                  }
                },
                "quantity_rows": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "label": {
                        "type": "string"
                      },
                      "value": {
                        "type": [
                          "number",
                          "null"
                        ]
                      }
                    },
                    "required": [
                      "label",
                      "value"
                    ]
                  }
                }
              },
              "required": [
                "order_tables",
                "capital_rows",
                "performance_rows",
                "quantity_rows"
              ]
            }""";

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
    private final String apiKey = System.getenv("GEMINI_API_KEY");
    private final long delayMs = Long.parseLong(env("OCR_REPLAY_DELAY_MS", "4000")); // 호출 간 간격 (분당 한도 대비)
    private final int maxCalls = Integer.parseInt(env("OCR_REPLAY_MAX_CALLS", "0")); // 이번 실행의 호출 상한 (0이면 무제한)
    private int calls; // 이번 실행에서 실제로 보낸 호출 수
    private boolean stopped; // 한도 소진·상한 도달 뒤 호출 중단

    @Test
    @DisplayName("보관 이미지로 조합별 결과를 비교해 보고서를 만든다")
    void replay() throws Exception {
        Path archive = Path.of(expandHome(System.getenv("OCR_REPLAY_DIR")));
        Path out = Path.of(expandHome(env("OCR_REPLAY_OUT", "build/ocr-replay")));
        List<Combo> combos = combos();
        List<Case> cases = loadCases(archive);
        assertThat(cases).as("보관 이미지가 있는 실행 폴더가 없음: " + archive).isNotEmpty();

        // 사례×조합마다 응답(캐시 우선)을 받아 같은 Parser·Reconciler로 최종 결과를 만든다
        Map<String, Map<String, Outcome>> results = new LinkedHashMap<>();
        Map<String, Outcome> production = new LinkedHashMap<>();
        for (Case c : cases) {
            Map<String, Outcome> row = new LinkedHashMap<>();
            for (Combo combo : combos) {
                row.put(combo.id(), run(out, c, combo));
            }
            results.put(c.key(), row);
            production.put(c.key(), productionOutcome(c.dir()));
        }

        // 기준값: 손으로 확인한 expected 파일 > 기준 조합(OCR_REPLAY_REFERENCE) > 조합 다수결(2개 이상 같고 단독 최다)
        String reference = env("OCR_REPLAY_REFERENCE", "");
        Map<String, Map<String, String>> expected = new LinkedHashMap<>();
        Map<String, Boolean> fromFile = new LinkedHashMap<>();
        for (Case c : cases) {
            Map<String, String> file = readExpected(out, c.key());
            fromFile.put(c.key(), file != null);
            Outcome ref = results.get(c.key()).get(reference);
            expected.put(c.key(), file != null ? file
                    : ref != null && ref.status() == Status.OK ? ref.fields() : majority(results.get(c.key()).values()));
        }

        Files.createDirectories(out);
        String publicText = publicReport(cases, combos, results, expected, fromFile, production, reference);
        if (combos.stream().anyMatch(cb -> cb.mode() == Mode.PADDLE)) publicText += paddleDigitReport(out, cases, expected);
        Files.writeString(out.resolve("report-public.md"), publicText, StandardCharsets.UTF_8);
        Files.writeString(out.resolve("report-detail.md"),
                detailReport(cases, combos, results, expected, production), StandardCharsets.UTF_8);
        writeTemplates(out, cases, combos, results, expected, fromFile);
        System.out.println("OCR 재생 비교: 사례 " + cases.size() + "건, 이번 호출 " + calls + "회"
                + (stopped ? " (중단됨 — 다시 실행하면 캐시를 이어 씀)" : "") + " → " + out.toAbsolutePath());
    }

    // ── 사례 수집 ─────────────────────────────────────────────

    // <root>/<yyyy-MM-dd>/<HHmmss>/image-N.bin 을 날짜·시각 순으로 모은다
    private static List<Case> loadCases(Path root) throws IOException {
        List<Case> cases = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try (Stream<Path> dates = Files.list(root)) {
            for (Path date : dates.filter(Files::isDirectory).sorted().toList()) {
                if (!date.getFileName().toString().matches("\\d{4}-\\d{2}-\\d{2}")) continue;
                try (Stream<Path> runs = Files.list(date)) {
                    for (Path run : runs.filter(Files::isDirectory).sorted().toList()) {
                        List<byte[]> images = readImages(run);
                        // 이미지가 없거나 같은 이미지로 다시 돌린 실행은 건너뛴다
                        if (images.isEmpty() || !seen.add(hash(images))) continue;
                        cases.add(new Case(date.getFileName() + "_" + run.getFileName(), run, images));
                    }
                }
            }
        }
        return cases;
    }

    private static List<byte[]> readImages(Path run) throws IOException {
        try (Stream<Path> files = Files.list(run)) {
            List<Path> paths = files.filter(p -> p.getFileName().toString().matches("image-\\d+\\.bin"))
                    .sorted((a, b) -> Integer.compare(index(a), index(b))).toList();
            List<byte[]> images = new ArrayList<>();
            for (Path p : paths) images.add(Files.readAllBytes(p));
            return images;
        }
    }

    private static int index(Path p) {
        return Integer.parseInt(p.getFileName().toString().replaceAll("\\D", ""));
    }

    private static String hash(List<byte[]> images) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            images.forEach(md::update);
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // OCR_REPLAY_COMBOS(쉼표 구분)로 고른다. current-high는 모델 효과만 따로 보고 싶을 때 추가
    private static List<Combo> combos() {
        String base = env("OCR_REPLAY_BASE_MODEL", "gemini-2.5-flash-lite");
        String high = env("OCR_REPLAY_HIGH_MODEL", "gemini-2.5-flash");
        Map<String, Combo> all = new LinkedHashMap<>();
        all.put("current", new Combo("current", base, Mode.CURRENT));
        all.put("schema", new Combo("schema", base, Mode.SCHEMA));
        all.put("rows", new Combo("rows", base, Mode.ROWS));
        all.put("rows-high", new Combo("rows-high", high, Mode.ROWS));
        all.put("current-high", new Combo("current-high", high, Mode.CURRENT));
        all.put("paddle", new Combo("paddle", PADDLE_MODEL, Mode.PADDLE));
        return Arrays.stream(env("OCR_REPLAY_COMBOS", "current,schema,rows,rows-high").split(","))
                .map(String::trim)
                .map(id -> Objects.requireNonNull(all.get(id), "알 수 없는 조합: " + id))
                .toList();
    }

    // ── 실행·평가 ─────────────────────────────────────────────

    private Outcome run(Path out, Case c, Combo combo) throws IOException, InterruptedException {
        Path cache = out.resolve("responses").resolve(c.key()).resolve(combo.id() + "--" + combo.model() + ".txt");
        if (!Files.exists(cache) && combo.mode() == Mode.PADDLE) {
            // 로컬 OCR은 이 도구가 부르지 않는다 — paddle_replay.py를 먼저 돌려야 한다
            return Outcome.fail(Status.NOT_RUN, "PaddleOCR 응답 없음 — tools/ocr-replay-paddle/paddle_replay.py 먼저 실행");
        }
        if (!Files.exists(cache)) {
            if (stopped || apiKey == null || apiKey.isBlank()) {
                return Outcome.fail(Status.NOT_RUN, apiKey == null || apiKey.isBlank() ? "GEMINI_API_KEY 없음" : "호출 중단");
            }
            if (maxCalls > 0 && calls >= maxCalls) {
                stopped = true;
                return Outcome.fail(Status.NOT_RUN, "OCR_REPLAY_MAX_CALLS 도달");
            }
            try {
                String text = call(combo, c.images());
                Files.createDirectories(cache.getParent());
                Files.writeString(cache, text, StandardCharsets.UTF_8);
            } catch (QuotaExhausted e) {
                stopped = true;
                System.out.println("호출 중단(한도 소진 또는 키 오류): " + e.getMessage());
                return Outcome.fail(Status.NOT_RUN, e.getMessage());
            } catch (IOException e) {
                return Outcome.fail(Status.API_FAIL, e.getMessage());
            }
        }
        return evaluate(Files.readString(cache, StandardCharsets.UTF_8), combo.mode());
    }

    // 응답 텍스트 → Parser → Reconciler. 운영 어댑터와 달리 재시도 없이 1회 결과로 판정한다
    static Outcome evaluate(String text, Mode mode) {
        try {
            GeminiOrderResult raw = mode == Mode.ROWS ? fromRows(text) : GeminiResponseParser.parse(text);
            OcrResultReconciler.Result result = OcrResultReconciler.reconcile(raw);
            if (result.orderTableError() != null) {
                return Outcome.fail(Status.TABLE_ERROR, result.orderTableError());
            }
            return new Outcome(Status.OK, snapshot(result.order()), result.warnings(),
                    submittable(result.order()), null);
        } catch (OcrException | IOException e) {
            return Outcome.fail(Status.PARSE_FAIL, e.getMessage());
        }
    }

    // 행 전용 응답을 라벨로 골라 현행 DTO에 채운다 — 현사이클 시작·실현수익은 Reconciler가 행에서 직접 고른다
    static GeminiOrderResult fromRows(String text) throws IOException {
        RowsResult rows = new JsonMapper().readValue(text.trim(), RowsResult.class);
        return new GeminiOrderResult(rows.orderTables(), null,
                findValue(rows.capitalRows(), "시작원금"), rows.capitalRows(), rows.performanceRows(), null,
                findValue(rows.performanceRows(), "평단"),
                findValue(rows.quantityRows(), "보유개수"), findValue(rows.quantityRows(), "누적개수"));
    }

    private static BigDecimal findValue(List<LabeledValue> rows, String label) {
        if (rows == null) return null;
        return rows.stream()
                .filter(r -> r.label() != null && r.label().replaceAll("\\s+", "").contains(label))
                .map(LabeledValue::value)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private static boolean submittable(ParsedOrder order) {
        try {
            order.requireSubmittable();
            return true;
        } catch (OcrValidationException e) {
            return false;
        }
    }

    // 운영에서 마지막으로 받은 응답을 현재 코드로 다시 해석 (참고용 — 11-26 이전 응답은 옛 프롬프트 형식)
    private static Outcome productionOutcome(Path run) throws IOException {
        try (Stream<Path> files = Files.list(run)) {
            Path last = files.filter(p -> p.getFileName().toString().matches("response-\\d+\\.txt"))
                    .max((a, b) -> Integer.compare(index(a), index(b))).orElse(null);
            return last == null ? Outcome.fail(Status.NOT_RUN, "보관 응답 없음")
                    : evaluate(Files.readString(last, StandardCharsets.UTF_8), Mode.CURRENT);
        }
    }

    // 비교용 정규화: 금액은 끝자리 0 제거, 수량은 KISTA가 읽는 값(OrderItem.quantity / ALL)
    static Map<String, String> snapshot(ParsedOrder o) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("buy", items(o.buyOrders()));
        m.put("sell", items(o.sellOrders()));
        m.put("currentCycleStart", num(o.currentCycleStart()));
        m.put("realizedPnl", num(o.currentCycleRealizedPnl()));
        m.put("avgPrice", num(o.avgPrice()));
        m.put("holdings", String.valueOf(o.holdings()));
        return m;
    }

    private static String items(List<OrderItem> items) {
        return items.stream()
                .map(i -> num(i.price()) + "x" + (i.quantity().isSubmittable() ? i.quantity().text() : "0")) // 이전 비교 결과와 같은 표기
                .collect(Collectors.joining(", ", "[", "]"));
    }

    private static String num(BigDecimal v) {
        return v == null ? "null" : v.stripTrailingZeros().toPlainString();
    }

    // 필드별로 성공한 조합 중 2개 이상이 같고 단독 최다인 값 — 아니면 판정 불가(null)
    static Map<String, String> majority(java.util.Collection<Outcome> outcomes) {
        Map<String, String> ref = new LinkedHashMap<>();
        for (String f : FIELDS) {
            Map<String, Long> counts = outcomes.stream().filter(o -> o.status() == Status.OK)
                    .collect(Collectors.groupingBy(o -> o.fields().get(f), LinkedHashMap::new, Collectors.counting()));
            long max = counts.values().stream().mapToLong(Long::longValue).max().orElse(0);
            List<String> top = counts.entrySet().stream().filter(e -> e.getValue() == max).map(Map.Entry::getKey).toList();
            ref.put(f, max >= 2 && top.size() == 1 ? top.get(0) : null);
        }
        return ref;
    }

    private static Map<String, String> readExpected(Path out, String key) throws IOException {
        Path file = out.resolve("expected").resolve(key + ".json");
        if (!Files.exists(file)) return null;
        return new JsonMapper().readValue(file.toFile(), new TypeReference<LinkedHashMap<String, String>>() {});
    }

    // 결과가 갈리거나 기준이 없는 사례만 템플릿을 만든다 — 이미지로 확인해 고친 뒤 expected/로 옮기면 기준이 된다
    private static void writeTemplates(Path out, List<Case> cases, List<Combo> combos,
                                       Map<String, Map<String, Outcome>> results,
                                       Map<String, Map<String, String>> expected, Map<String, Boolean> fromFile) throws IOException {
        Path dir = out.resolve("expected-template");
        for (Case c : cases) {
            if (fromFile.get(c.key()) || !needsReview(combos, results.get(c.key()), expected.get(c.key()))) continue;
            Map<String, String> draft = new LinkedHashMap<>(expected.get(c.key()));
            // 판정 불가 필드는 첫 성공 조합 값으로 채워 둔다
            Outcome first = results.get(c.key()).values().stream().filter(o -> o.status() == Status.OK).findFirst().orElse(null);
            for (String f : FIELDS) {
                if (draft.get(f) == null && first != null) draft.put(f, first.fields().get(f));
            }
            Files.createDirectories(dir);
            MAPPER.writeValue(dir.resolve(c.key() + ".json").toFile(), draft);
        }
    }

    private static boolean needsReview(List<Combo> combos, Map<String, Outcome> row, Map<String, String> ref) {
        return ref.containsValue(null) || combos.stream().anyMatch(cb -> !mismatches(row.get(cb.id()), ref).isEmpty());
    }

    // 기준과 다른 필드 이름 — 실패면 전 필드, 기준이 판정 불가인 필드는 비교하지 않는다
    private static List<String> mismatches(Outcome o, Map<String, String> ref) {
        if (o.status() != Status.OK) return FIELDS;
        return FIELDS.stream().filter(f -> ref.get(f) != null && !ref.get(f).equals(o.fields().get(f))).toList();
    }

    // ── 보고서 ───────────────────────────────────────────────

    // git(findings/06)에 옮겨도 되는 보고서 — 금액·수량 값은 넣지 않고 일치 여부와 필드 이름만
    private static String publicReport(List<Case> cases, List<Combo> combos, Map<String, Map<String, Outcome>> results,
                                       Map<String, Map<String, String>> expected, Map<String, Boolean> fromFile,
                                       Map<String, Outcome> production, String reference) {
        List<Case> decided = cases.stream().filter(c -> !expected.get(c.key()).containsValue(null)).toList();
        long manual = fromFile.values().stream().filter(b -> b).count();
        StringBuilder sb = new StringBuilder();
        sb.append("# OCR 재생 비교 결과\n\n");
        sb.append("- 사례: ").append(cases.size()).append("건 (").append(cases.get(0).key()).append(" ~ ")
                .append(cases.get(cases.size() - 1).key()).append(")\n");
        sb.append("- 기준: 이미지로 확인한 기준 ").append(manual).append("건, ")
                .append(reference.isBlank() ? "조합 다수결 " : "기준 조합(" + reference + ") 또는 다수결 ")
                .append(decided.size() - decided.stream().filter(c -> fromFile.get(c.key())).count())
                .append("건, 기준 없음 ").append(cases.size() - decided.size()).append("건\n");
        sb.append("- 1회 호출 결과로 판정(운영의 재시도 없음). 일치율 분모는 기준이 모든 필드에 있는 사례\n\n");

        sb.append("| 조합 | 모델 | 전 필드 일치 | 응답 성공 | JSON 파싱 실패 | 표 구조 오류 | 호출 실패·미실행 | 경고 발생 | 전송 차단 |\n");
        sb.append("|---|---|---|---|---|---|---|---|---|\n");
        for (Combo cb : combos) {
            List<Outcome> all = cases.stream().map(c -> results.get(c.key()).get(cb.id())).toList();
            long match = decided.stream().filter(c -> mismatches(results.get(c.key()).get(cb.id()), expected.get(c.key())).isEmpty()).count();
            sb.append("| ").append(cb.id()).append(" | ").append(cb.model()).append(" | ")
                    .append(match).append("/").append(decided.size()).append(" | ")
                    .append(count(all, Status.OK)).append(" | ").append(count(all, Status.PARSE_FAIL)).append(" | ")
                    .append(count(all, Status.TABLE_ERROR)).append(" | ")
                    .append(count(all, Status.API_FAIL) + count(all, Status.NOT_RUN)).append(" | ")
                    .append(all.stream().filter(o -> !o.warnings().isEmpty()).count()).append(" | ")
                    .append(all.stream().filter(o -> o.status() == Status.OK && !o.submittable()).count()).append(" |\n");
        }

        sb.append("\n## 필드별 불일치 (성공한 응답 중, 기준이 있는 필드만)\n\n| 필드 |");
        combos.forEach(cb -> sb.append(" ").append(cb.id()).append(" |"));
        sb.append("\n|---|").append("---|".repeat(combos.size())).append("\n");
        for (String f : FIELDS) {
            sb.append("| ").append(f).append(" |");
            for (Combo cb : combos) {
                long n = cases.stream().filter(c -> {
                    Outcome o = results.get(c.key()).get(cb.id());
                    String ref = expected.get(c.key()).get(f);
                    return o.status() == Status.OK && ref != null && !ref.equals(o.fields().get(f));
                }).count();
                sb.append(" ").append(n).append(" |");
            }
            sb.append("\n");
        }

        sb.append("\n## 사례별 (✓ 일치, 필드 이름 = 기준과 다름, 기준 없는 필드는 ?)\n\n| 사례 | 기준 |");
        combos.forEach(cb -> sb.append(" ").append(cb.id()).append(" |"));
        sb.append(" 운영 응답 재해석 |\n|---|---|").append("---|".repeat(combos.size() + 1)).append("\n");
        for (Case c : cases) {
            Map<String, String> ref = expected.get(c.key());
            Outcome refCombo = results.get(c.key()).get(reference);
            String refLabel = fromFile.get(c.key()) ? "확인"
                    : refCombo != null && refCombo.status() == Status.OK ? "기준 조합" : ref.containsValue(null)
                    ? "다수결(" + FIELDS.stream().filter(f -> ref.get(f) == null).collect(Collectors.joining(",")) + " ?)" : "다수결";
            sb.append("| ").append(c.key()).append(" | ").append(refLabel).append(" |");
            combos.forEach(cb -> sb.append(" ").append(cell(results.get(c.key()).get(cb.id()), ref)).append(" |"));
            sb.append(" ").append(cell(production.get(c.key()), ref)).append(" |\n");
        }
        return sb.toString();
    }

    // PaddleOCR 숫자 판독률 — 기준 값의 숫자가 원시 판독(tokens.json) 어딘가에 그대로 있는지. 행 묶기와 따로 글자 판독만 본다
    static String paddleDigitReport(Path out, List<Case> cases, Map<String, Map<String, String>> expected) throws IOException {
        StringBuilder sb = new StringBuilder("\n## PaddleOCR 숫자 판독 (기준 값의 숫자가 판독 글자에 있는지, 0 제외)\n\n");
        sb.append("| 사례 | 주문표 숫자 | 그 밖의 숫자 |\n|---|---|---|\n");
        int[] total = new int[4]; // 주문 찾음, 주문 전체, 그 밖 찾음, 그 밖 전체
        for (Case c : cases) {
            Path file = out.resolve("paddle").resolve(c.key()).resolve("tokens.json");
            if (!Files.exists(file)) {
                sb.append("| ").append(c.key()).append(" | 판독 없음 | 판독 없음 |\n");
                continue;
            }
            List<BigDecimal> read = tokenNumbers(file);
            Map<String, String> ref = expected.get(c.key());
            int[] row = new int[4];
            for (String f : FIELDS) {
                boolean order = f.equals("buy") || f.equals("sell");
                for (BigDecimal n : fieldNumbers(ref.get(f))) {
                    boolean found = read.stream().anyMatch(r -> r.compareTo(n) == 0);
                    row[order ? 0 : 2] += found ? 1 : 0;
                    row[order ? 1 : 3]++;
                }
            }
            for (int i = 0; i < 4; i++) total[i] += row[i];
            sb.append("| ").append(c.key()).append(" | ").append(row[0]).append("/").append(row[1])
                    .append(" | ").append(row[2]).append("/").append(row[3]).append(" |\n");
        }
        sb.append("| 합계 | ").append(total[0]).append("/").append(total[1]).append(" | ")
                .append(total[2]).append("/").append(total[3]).append(" |\n");
        return sb.toString();
    }

    // 판독 글자 속 숫자를 모두 꺼낸다 — $·쉼표를 지우고 부호는 무시(절댓값)
    static List<BigDecimal> tokenNumbers(Path tokensJson) throws IOException {
        List<Map<String, Object>> tokens = new JsonMapper().readValue(tokensJson.toFile(),
                new TypeReference<List<Map<String, Object>>>() {});
        Pattern number = Pattern.compile("\\d+(?:\\.\\d+)?");
        List<BigDecimal> numbers = new ArrayList<>();
        for (Map<String, Object> t : tokens) {
            Matcher m = number.matcher(String.valueOf(t.get("text")).replaceAll("[$,\\s]", ""));
            while (m.find()) numbers.add(new BigDecimal(m.group()));
        }
        return numbers;
    }

    // 비교용 정규화 값("[64.1x10, 63.2xALL]", "11783.18")에서 0이 아닌 숫자만 꺼낸다
    static List<BigDecimal> fieldNumbers(String value) {
        if (value == null) return List.of();
        return Arrays.stream(value.split("[\\[\\],x\\s]+"))
                .filter(s -> s.matches("-?\\d+(?:\\.\\d+)?"))
                .map(s -> new BigDecimal(s).abs())
                .filter(n -> n.signum() != 0)
                .toList();
    }

    private static String cell(Outcome o, Map<String, String> ref) {
        if (o.status() != Status.OK) return o.status().name();
        List<String> diff = mismatches(o, ref);
        return diff.isEmpty() ? "✓" : String.join(",", diff);
    }

    private static long count(List<Outcome> outcomes, Status status) {
        return outcomes.stream().filter(o -> o.status() == status).count();
    }

    // 로컬 확인용 — 값·경고 원문이 들어가므로 git에 올리지 않는다
    private static String detailReport(List<Case> cases, List<Combo> combos, Map<String, Map<String, Outcome>> results,
                                       Map<String, Map<String, String>> expected, Map<String, Outcome> production) {
        StringBuilder sb = new StringBuilder("# OCR 재생 비교 상세 (로컬 전용, git 금지)\n");
        for (Case c : cases) {
            sb.append("\n## ").append(c.key()).append("\n\n보관 폴더: ").append(c.dir()).append("\n\n| 필드 | 기준 |");
            combos.forEach(cb -> sb.append(" ").append(cb.id()).append(" |"));
            sb.append(" 운영 |\n|---|---|").append("---|".repeat(combos.size() + 1)).append("\n");
            for (String f : FIELDS) {
                sb.append("| ").append(f).append(" | ").append(Objects.toString(expected.get(c.key()).get(f), "?")).append(" |");
                combos.forEach(cb -> sb.append(" ").append(value(results.get(c.key()).get(cb.id()), f)).append(" |"));
                sb.append(" ").append(value(production.get(c.key()), f)).append(" |\n");
            }
            for (Combo cb : combos) {
                Outcome o = results.get(c.key()).get(cb.id());
                if (o.error() != null) sb.append("\n- ").append(cb.id()).append(" ").append(o.status()).append(": ").append(o.error());
                o.warnings().forEach(w -> sb.append("\n- ").append(cb.id()).append(" 경고: ").append(w));
                if (o.status() == Status.OK && !o.submittable()) sb.append("\n- ").append(cb.id()).append(" 전송 차단");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    private static String value(Outcome o, String field) {
        return o.status() == Status.OK ? o.fields().get(field) : o.status().name();
    }

    // ── Gemini 호출 ───────────────────────────────────────────

    private String call(Combo combo, List<byte[]> images) throws IOException, InterruptedException {
        String body = MAPPER.writeValueAsString(request(combo, images));
        HttpRequest request = HttpRequest.newBuilder(URI.create(ENDPOINT.formatted(combo.model())))
                .timeout(Duration.ofMinutes(3))
                .header("Content-Type", "application/json")
                // 키는 헤더로만 — URL에 넣으면 예외 메시지에 남는다
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        // 503·500은 30초 간격 3회까지, 429는 한도 소진으로 보고 즉시 중단
        for (int attempt = 1; ; attempt++) {
            if (calls > 0) Thread.sleep(delayMs);
            calls++;
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            int code = response.statusCode();
            if (code == 200) return extractText(response.body());
            if (code == 429) throw new QuotaExhausted(combo.model());
            // 키가 틀리거나 권한이 없으면 모든 호출이 같은 이유로 실패하니 바로 멈춘다
            if (code == 401 || code == 403 || (code == 400 && response.body().contains("API_KEY_INVALID"))) {
                throw new QuotaExhausted("API 키 오류 HTTP " + code);
            }
            if ((code == 503 || code == 500) && attempt < 3) {
                Thread.sleep(30_000);
                continue;
            }
            // 보고서 한 줄에 들어가도록 줄바꿈을 접는다
            String brief = response.body().replaceAll("\\s+", " ");
            throw new IOException("HTTP " + code + " " + brief.substring(0, Math.min(300, brief.length())));
        }
    }

    private static String extractText(String body) throws IOException {
        JsonNode parts = MAPPER.readTree(body).path("candidates").path(0).path("content").path("parts");
        // 생각(thought) 파트를 빼고 텍스트만 잇는다
        String text = java.util.stream.StreamSupport.stream(parts.spliterator(), false)
                .filter(p -> !p.path("thought").asBoolean(false))
                .map(p -> p.path("text").asText(""))
                .collect(Collectors.joining());
        if (text.isBlank()) throw new IOException("응답 텍스트 없음: " + body.substring(0, Math.min(300, body.length())));
        return text;
    }

    // 운영 GeminiClient.buildRequest와 같은 형태 — 조합에 따라 프롬프트와 responseJsonSchema만 다르다
    static Map<String, Object> request(Combo combo, List<byte[]> images) throws IOException {
        List<Object> parts = new ArrayList<>();
        parts.add(Map.of("text", combo.mode() == Mode.ROWS ? ROWS_PROMPT : GeminiClient.PROMPT));
        for (byte[] img : images) {
            parts.add(Map.of("inline_data", Map.of("mime_type", "image/png",
                    "data", Base64.getEncoder().encodeToString(img))));
        }
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("temperature", 0);
        config.put("responseMimeType", "application/json");
        if (combo.mode() == Mode.SCHEMA) config.put("responseJsonSchema", currentSchema());
        if (combo.mode() == Mode.ROWS) config.put("responseJsonSchema", MAPPER.readTree(ROWS_SCHEMA));
        return Map.of("contents", List.of(Map.of("parts", parts)), "generationConfig", config);
    }

    // 현행 프롬프트 필드 그대로, 형식은 후보와 같은 JSON Schema. 수량은 소수 금액 오독 감지가 살아 있도록 number
    static Map<String, Object> currentSchema() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("price", nullable("number"));
        row.put("qty", Map.of("anyOf", List.of(Map.of("type", "integer"),
                Map.of("type", "string", "enum", List.of("ALL")), Map.of("type", "null"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("header", Map.of("type", "string"));
        table.put("rows", Map.of("type", "array", "items", object(row)));
        Map<String, Object> labeled = new LinkedHashMap<>();
        labeled.put("label", Map.of("type", "string"));
        labeled.put("value", nullable("number"));

        Map<String, Object> props = new LinkedHashMap<>();
        props.put("order_tables", Map.of("type", "array", "items", object(table)));
        props.put("current_cycle_start", nullable("number"));
        props.put("season_start_capital", nullable("number"));
        props.put("capital_rows", Map.of("type", "array", "items", object(labeled)));
        props.put("performance_rows", Map.of("type", "array", "items", object(labeled)));
        props.put("current_cycle_realized_pnl", nullable("number"));
        props.put("avg_price", nullable("number"));
        props.put("holding_qty", nullable("number"));
        props.put("cumulative_qty", nullable("number"));
        props.put("buy_qty", nullable("number"));
        return object(props);
    }

    // 모든 속성을 required로 — 값이 없으면 생략하지 말고 null을 내게 한다
    private static Map<String, Object> object(Map<String, Object> props) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.copyOf(props.keySet()));
        return schema;
    }

    private static Map<String, Object> nullable(String type) {
        return Map.of("type", List.of(type, "null"));
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    private static String expandHome(String path) {
        return path.startsWith("~/") ? System.getProperty("user.home") + path.substring(1) : path;
    }
}
