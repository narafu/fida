package com.fida.adapter.out.ocr;

import com.fida.domain.exception.OcrException;
import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.model.ParsedOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("GeminiVisionAdapter 테스트")
class GeminiVisionAdapterTest {

    // 잔금·평단은 읽었는데 보유 수량만 못 읽은 응답
    private static final String LOST_HOLDINGS = withRealizedPnl(OcrFixtures.load("cycle-start-basis-without-holdings"));

    // 모든 필수값을 읽어 전송할 수 있는 응답
    private static final String COMPLETE = """
            {"order_tables":[{"header":"매수가","rows":[]},{"header":"매도가","rows":[{"price":152.95,"qty":7}]}],\
            "current_cycle_start":5000,"current_cycle_realized_pnl":0,"avg_price":131.782,"holding_qty":35}""";

    private static final String API_KEY = "test-key";
    private static final String GEMINI_ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent";

    private static final JsonMapper OBJECT_MAPPER = new JsonMapper(); // 픽스처 → 응답 봉투 직렬화

    private MockRestServiceServer mockServer;
    private RestClient restClient;
    private GeminiVisionAdapter adapter;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
        adapter = adapterWith(Duration.ZERO); // 테스트에서 대기 시간 제거
    }

    private GeminiVisionAdapter adapterWith(Duration retryDelay) {
        var properties = new GeminiProperties(API_KEY, retryDelay);
        return new GeminiVisionAdapter(new GeminiClient(restClient, properties), mock(OcrArchive.class), properties);
    }

    @Test
    @DisplayName("```json 블록으로 감싸인 응답도 파싱한다")
    void analyze_parses_json_fenced_block() {
        String geminiJson = envelope("fenced-empty");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.buyOrders()).isEmpty();
        assertThat(result.holdings()).isZero();
    }

    @Test
    @DisplayName("Gemini 요청 본문은 프롬프트와 이미지 하나를 순서대로 담는다")
    void analyze_sends_prompt_and_single_image() {
        String expected = OBJECT_MAPPER.writeValueAsString(Map.of(
                "contents", List.of(Map.of("parts", List.of(
                        Map.of("text", GeminiClient.PROMPT),
                        Map.of("inline_data", Map.of("mime_type", "image/png", "data", "AQID"))))),
                "generationConfig", Map.of("temperature", 0, "responseMimeType", "application/json")));
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andExpect(content().json(expected, JsonCompareMode.STRICT))
                .andRespond(withSuccess(envelope("fenced-empty"), MediaType.APPLICATION_JSON));

        adapter.analyze(new byte[]{1, 2, 3});

        mockServer.verify();
    }

    @Test
    @DisplayName("프롬프트가 의도치 않게 바뀌지 않는다 — 바꿀 때는 보관 이미지 재생 비교(OcrReplayRunner)를 거친 뒤 해시를 갱신한다")
    void prompt_is_unchanged() throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(GeminiClient.PROMPT.getBytes(StandardCharsets.UTF_8));

        assertThat(HexFormat.of().formatHex(digest))
                .isEqualTo("83c6ddb0d73f94e5e557e2433ad0fee5e2aeb2bbf4e0a8c0346fc7d4e61a5dcb");
    }

    @Test
    @DisplayName("holdings 프롬프트는 누적개수를 보유 수량 후보로 안내한다")
    void prompt_includes_cumulative_holdings_guidance() {
        String prompt = GeminiClient.PROMPT;

        assertThat(prompt).contains("누적개수");
    }

    @Test
    @DisplayName("capital_rows 프롬프트는 맨 위 요약줄의 분수형 현사이클시작을 제외하도록 안내한다")
    void prompt_excludes_summary_row_current_cycle_fraction_from_capital_rows() throws Exception {
        // 운영 사례(2026-08-14): 맨 위 요약줄 "현사이클시작 | 7/10"(분수, 금액 아님)이
        // capital_rows에 잘못 섞여 들어가 "7/10"이 710으로 오파싱되고 현사이클 시작 값으로 잘못 기록됨
        String prompt = GeminiClient.PROMPT;

        assertThat(prompt).contains("분수 형태").contains("capital_rows에 절대 포함하지 말 것");
    }

    // 픽스처 본문을 Gemini generateContent 응답 봉투로 감싼다
    private static String envelope(String fixture) {
        return envelopeText(OcrFixtures.load(fixture));
    }

    private static String envelopeText(String responseText) {
        return OBJECT_MAPPER.writeValueAsString(Map.of("candidates", List.of(
                Map.of("content", Map.of("parts", List.of(Map.of("text", responseText)))))));
    }

    @Test
    @DisplayName("생각 파트는 빼고 여러 텍스트 파트를 이어 파싱한다")
    void analyze_skips_thought_parts_and_joins_text_parts() {
        String json = OcrFixtures.load("fenced-empty");
        int mid = json.length() / 2;
        String geminiJson = OBJECT_MAPPER.writeValueAsString(Map.of("candidates", List.of(
                Map.of("content", Map.of("parts", List.of(
                        Map.of("text", "표를 읽는 중", "thought", true),
                        Map.of("text", json.substring(0, mid)),
                        Map.of("text", json.substring(mid))))))));
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.buyOrders()).isEmpty();
        assertThat(result.holdings()).isZero();
    }

    @Test
    @DisplayName("Gemini 응답 텍스트가 없으면 OcrException을 던진다")
    void analyze_throws_when_no_response_text() {
        String geminiJson = """
                {"candidates":[{"content":{"parts":[{"text":""}]}}]}
                """;
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andExpect(header("x-goog-api-key", API_KEY))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrException.class);

        // 실패 알림은 TradingRunService 한 곳에서만 — OCR 어댑터는 보내지 않는다
    }

    @Test
    @DisplayName("503 오류가 3회 이어지면 OcrException을 던진다")
    void analyze_retries_three_times_on_503_then_fails() {
        for (int i = 0; i < 3; i++) {
            mockServer.expect(requestTo(GEMINI_ENDPOINT))
                    .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        }

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrException.class)
                .hasMessageContaining("503");

        mockServer.verify();
        // 실패 알림은 TradingRunService 한 곳에서만 — OCR 어댑터는 보내지 않는다
    }

    @Test
    @DisplayName("503 오류 후 재시도에서 성공하면 정상 결과를 반환한다")
    void analyze_succeeds_after_503_retry() {
        String geminiJson = envelope("empty-holdings-zero");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.buyOrders()).isEmpty();
        mockServer.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 504})
    @DisplayName("500·502·504도 503처럼 다시 요청하고, 회복되면 정상 결과를 반환한다")
    void analyze_retries_transient_server_errors(int status) {
        expectResponses(withStatus(HttpStatus.valueOf(status)),
                withSuccess(envelope("empty-holdings-zero"), MediaType.APPLICATION_JSON));

        assertThat(adapter.analyze(new byte[]{1}).order().buyOrders()).isEmpty();
        mockServer.verify();
    }

    @Test
    @DisplayName("일시 서버 오류로 3회를 다 쓰면 마지막 상태 코드로 실패를 알린다")
    void analyze_reports_last_transient_status_when_exhausted() {
        expectResponses(withStatus(HttpStatus.SERVICE_UNAVAILABLE), withStatus(HttpStatus.SERVICE_UNAVAILABLE),
                withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrException.class)
                .hasMessage("Gemini API 502 오류 3회 재시도 후 실패");
        mockServer.verify();
    }

    @Test
    @DisplayName("429 외 4xx는 재시도 없이 요청 거부로 실패하고 응답 본문 앞부분을 사유로 남긴다")
    void analyze_reports_rejected_request_with_body_excerpt() {
        String body = "{\"error\":{\"code\":400,\"message\":\"Unable to process input image.\"}}";
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON).body(body));

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrException.class)
                .isNotInstanceOf(RetryableOcrException.class)
                .hasMessage("Gemini 요청 거부: 400 " + body);
        mockServer.verify(); // 1회만 호출됨
    }

    @Test
    @DisplayName("요청 거부 사유는 200자까지만 남긴다")
    void analyze_truncates_rejected_request_body() {
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).body("x".repeat(500)));

        var failure = catchThrowable(() -> adapter.analyze(new byte[]{1}));

        assertThat(failure).hasMessage("Gemini 요청 거부: 403 " + "x".repeat(200));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 186}) // 본문 앞, 키 앞 10자가 200자 안에 들어오는 경계
    @DisplayName("요청 거부 사유에 설정된 API 키와 api_key 값이 나오면 자르기 전에 가린다")
    void analyze_masks_api_key_in_rejected_request_body(int padding) {
        String fakeKey = "AIzaFakeKeyForMaskingTest0123456789";
        var properties = new GeminiProperties(fakeKey, Duration.ZERO);
        var maskingAdapter = new GeminiVisionAdapter(new GeminiClient(restClient, properties), mock(OcrArchive.class), properties);
        String body = "x".repeat(padding) + "key " + fakeKey + " is invalid, api_key: other-secret-value";
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).body(body));

        var failure = catchThrowable(() -> maskingAdapter.analyze(new byte[]{1}));

        assertThat(failure).isInstanceOf(OcrException.class);
        assertThat(failure.getMessage())
                .startsWith("Gemini 요청 거부: 400 ")
                .doesNotContain(fakeKey.substring(0, 6))
                .doesNotContain("other-secret");
        if (padding == 0) {
            assertThat(failure.getMessage()).contains("key *** is invalid, api_key: ***");
        }
        assertThat(failure.getCause()).isNull(); // 원래 예외 메시지에는 가리지 않은 본문이 있어 실패 로그로 새지 않게 붙이지 않는다
    }

    @Test
    @DisplayName("429 실패도 가리지 않은 응답 본문을 담은 원래 예외를 cause로 붙이지 않는다")
    void analyze_429_failure_has_no_unmasked_cause() {
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).body("quota for key " + API_KEY));

        var failure = catchThrowable(() -> adapter.analyze(new byte[]{1}));

        assertThat(failure).hasMessage("Gemini API 한도 초과 (429)").hasNoCause();
    }

    @Test
    @DisplayName("500을 3번 받아 실패하면 마지막 상태 코드로 알리고 응답 본문을 담은 원래 예외를 붙이지 않는다")
    void analyze_500_exhausted_failure_has_no_cause() {
        for (int i = 0; i < 3; i++) {
            mockServer.expect(requestTo(GEMINI_ENDPOINT))
                    .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("internal error for key " + API_KEY));
        }

        var failure = catchThrowable(() -> adapter.analyze(new byte[]{1}));

        assertThat(failure).isInstanceOf(OcrException.class)
                .hasMessage("Gemini API 500 오류 3회 재시도 후 실패")
                .hasNoCause();
        mockServer.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {501, 599}) // 일시 오류가 아닌 5xx, 표준이 아닌 상태 코드
    @DisplayName("일시 오류가 아닌 5xx와 표준이 아닌 상태 코드는 1번만 호출하고 상태 숫자만 남긴다 — 본문·원래 예외는 붙이지 않는다")
    void analyze_non_transient_status_failure_has_no_body_or_cause(int status) {
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withRawStatus(status).body("server said key " + API_KEY));

        var failure = catchThrowable(() -> adapter.analyze(new byte[]{1}));

        assertThat(failure).isInstanceOf(OcrException.class)
                .isNotInstanceOf(RetryableOcrException.class)
                .hasMessage("Gemini API 오류: " + status)
                .hasNoCause();
        assertThat(failure.getMessage()).doesNotStartWith("Gemini API 통신 오류");
        mockServer.verify(); // 1회만 호출됨
    }

    @Test
    @DisplayName("429 할당량 초과는 통신 오류가 아니라 한도 초과로 분류한다")
    void analyze_classifies_429_quota_exceeded() {
        String quotaExceededBody = """
                {
                  "error": {
                    "code": 429,
                    "message": "You exceeded your current quota",
                    "status": "RESOURCE_EXHAUSTED"
                  }
                }
                """;
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(quotaExceededBody));

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrException.class)
                .hasMessageContaining("한도 초과 (429)")
                .hasMessageNotContaining("통신 오류");

        mockServer.verify();
        // 실패 알림은 TradingRunService 한 곳에서만 — OCR 어댑터는 보내지 않는다
    }

    @Test
    @DisplayName("프롬프트는 누적실현수익 등 금액을 수량 필드에 넣지 않도록 안내한다")
    void prompt_forbids_amounts_in_quantity_fields() {
        String prompt = GeminiClient.PROMPT;

        assertThat(prompt)
                .contains("수량 필드에 절대 넣지 말 것")
                .contains("누적실현수익")
                .contains("당일실현")
                .doesNotContain("\"holdings\"");
    }

    @Test
    @DisplayName("동일 이미지에 항상 같은 결과를 얻기 위해 temperature 0을 요청에 포함한다")
    void request_includes_zero_temperature_for_deterministic_output() {
        String geminiJson = envelope("empty-holdings-zero");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andExpect(content().string(containsString("\"temperature\":0")))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        adapter.analyze(new byte[]{1});

        mockServer.verify();
    }

    @Test
    @DisplayName("current_cycle_start가 season_start_capital과 같으면 혼동 가능성을 경고 로그로 남긴다")
    void analyze_warns_when_current_cycle_start_matches_season_start_capital() {
        // 운영 사례: "현사이클 시작 $"과 "시즌1 시작원금 $"을 혼동해 같은 값(10000.00)을 반환한 케이스 재현
        String geminiJson = envelope("season-capital-match");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        var reading = adapter.analyze(new byte[]{1});

        assertThat(reading.order().currentCycleStart()).isEqualByComparingTo(new BigDecimal("10000.00"));
        // 경고는 알림 대신 결과에 담겨 application으로 간다
        assertThat(reading.warnings()).singleElement().asString().contains("season_start_capital");
    }

    @Test
    @DisplayName("mime_type은 항상 image/png로 전송한다")
    void request_always_sends_png_mime_type() {
        String geminiJson = envelope("empty-holdings-zero");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andExpect(content().string(containsString("\"mime_type\":\"image/png\"")))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        adapter.analyze(new byte[]{1});

        mockServer.verify();
    }

    @Test
    @DisplayName("holdings=0인데 SELL 주문이 있으면 재요청해 완전한 응답을 얻는다")
    void analyze_retries_when_holdings_missing_with_sell_orders_present() {
        // 운영 사례(2026-08-14): 우측 자금 표를 통째로 못 읽어 holdings 관련 필드가 전부 null(=0)로
        // 파싱됐지만 SELL 주문은 정상 파싱됨 — 재요청 시 두 번째 응답에서 holdings를 확보한다
        String incomplete = envelope("sell-holdings-missing");
        String complete = envelope("sell-holdings-present");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(incomplete, MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(complete, MediaType.APPLICATION_JSON));

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.holdings()).isEqualTo(35);
        mockServer.verify();
    }

    @Test
    @DisplayName("재시도해도 holdings가 계속 누락되면 마지막 응답을 그대로 반환한다")
    void analyze_returns_last_result_when_holdings_stays_missing_after_retries() {
        String incomplete = envelope("sell-holdings-missing");
        for (int i = 0; i < 3; i++) {
            mockServer.expect(requestTo(GEMINI_ENDPOINT))
                    .andRespond(withSuccess(incomplete, MediaType.APPLICATION_JSON));
        }

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.holdings()).isZero();
        assertThat(result.sellOrders()).hasSize(1);
        mockServer.verify();
    }

    @Test
    @DisplayName("일시 오류가 아닌 서버 오류는 재시도 없이 즉시 실패한다")
    void analyze_fails_immediately_on_non_transient_server_error() {
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withStatus(HttpStatus.NOT_IMPLEMENTED)); // 501 — 500은 일시 오류로 재요청한다

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrException.class);

        mockServer.verify(); // 1회만 호출됨
        // 실패 알림은 TradingRunService 한 곳에서만 — OCR 어댑터는 보내지 않는다
    }

    @Test
    @DisplayName("문법 오류 JSON 응답을 막기 위해 JSON 응답 모드를 요청에 포함한다")
    void request_includes_json_response_mime_type() {
        String geminiJson = envelope("minimal-empty");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andExpect(content().string(containsString("\"responseMimeType\":\"application/json\"")))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        adapter.analyze(new byte[]{1});

        mockServer.verify();
    }

    @Test
    @DisplayName("JSON 파싱 실패 시 재요청해 다음 응답으로 파싱한다")
    void analyze_retries_on_json_parse_failure() {
        // 따옴표 없는 콤마 숫자 — JSON 문법 오류
        String invalid = envelope("invalid-fenced-comma");
        String valid = envelope("valid-quoted-comma");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(invalid, MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(valid, MediaType.APPLICATION_JSON));

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.currentCycleStart()).isEqualByComparingTo(new BigDecimal("14299.87"));
        mockServer.verify();
    }

    @Test
    @DisplayName("JSON 파싱이 모든 시도에서 실패하면 Jackson 실패 원인을 포함한 예외를 던진다")
    void analyze_throws_with_parse_reason_after_all_attempts_fail() {
        String invalid = envelope("invalid-comma");
        for (int i = 0; i < 3; i++) {
            mockServer.expect(requestTo(GEMINI_ENDPOINT))
                    .andRespond(withSuccess(invalid, MediaType.APPLICATION_JSON));
        }

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrException.class)
                .hasMessageContaining("Gemini JSON 파싱 실패")
                .hasMessageContaining("line 1");
        mockServer.verify();
        // 실패 알림은 TradingRunService 한 곳에서만 — OCR 어댑터는 보내지 않는다
    }

    @Test
    @DisplayName("holdings 누락 의심 결과를 확보한 뒤 재요청이 503으로 끝나면 확보한 결과를 반환한다")
    void analyze_returns_suspicious_result_when_later_attempts_fail_with_503() {
        String incomplete = envelope("sell-holdings-missing-minimal");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(incomplete, MediaType.APPLICATION_JSON));
        for (int i = 0; i < 2; i++) {
            mockServer.expect(requestTo(GEMINI_ENDPOINT))
                    .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        }

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.sellOrders()).hasSize(1);
        mockServer.verify();
    }

    @Test
    @DisplayName("이미지가 없으면 Gemini를 호출하지 않고 거부한다")
    void analyze_rejects_missing_image_without_calling_gemini() {
        assertThatThrownBy(() -> adapter.analyze(null))
                .isInstanceOf(IllegalArgumentException.class);

        mockServer.verify(); // 기대 요청 없음 — 호출되면 실패
    }

    @Test
    @DisplayName("수량·가격이 단위·콤마가 붙은 문자열로 와도 숫자로 파싱한다")
    void analyze_parses_quantity_and_price_strings_leniently() {
        String geminiJson = envelope("lenient-strings");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.buyOrders().get(0).price()).isEqualByComparingTo(new BigDecimal("1234.5"));
        assertThat(result.holdings()).isEqualTo(35);
        mockServer.verify();
    }

    @Test
    @DisplayName("닫히지 않은 코드펜스·앞뒤 설명 문장이 붙은 응답도 JSON 본문만 추출해 파싱한다")
    void analyze_extracts_json_from_unclosed_fence() {
        String geminiJson = envelope("unclosed-fence");
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.holdings()).isEqualTo(12);
        mockServer.verify();
    }

    @Test
    @DisplayName("order_tables 구조 오류는 재요청하고 다음 정상 응답을 반환한다")
    void analyze_retries_on_order_table_structure_error() {
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(envelope("order-tables-duplicate-buy"), MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withSuccess(envelope("order-tables-sell-only-regression"), MediaType.APPLICATION_JSON));

        ParsedOrder result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.sellOrders()).hasSize(3);
        mockServer.verify(); // 정확히 2회 호출
    }

    @Test
    @DisplayName("order_tables 구조 오류가 3회 모두 반복되면 결과를 채택하지 않고 OcrException을 던진다")
    void analyze_throws_when_order_table_structure_error_persists() {
        for (int i = 0; i < 3; i++) {
            mockServer.expect(requestTo(GEMINI_ENDPOINT))
                    .andRespond(withSuccess(envelope("order-tables-duplicate-buy"), MediaType.APPLICATION_JSON));
        }

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrException.class)
                .hasMessageContaining("order_tables");

        mockServer.verify();
        // 실패 알림은 TradingRunService 한 곳에서만 — OCR 어댑터는 보내지 않는다
    }

    @Test
    @DisplayName("503 대기 중 중단되면 다시 요청하지 않고 중단 신호를 보존한 채 실패한다")
    void analyze_stops_without_retry_when_interrupted() {
        adapter = adapterWith(Duration.ofMinutes(1));
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        Thread.currentThread().interrupt();
        Throwable failure = catchThrowable(() -> adapter.analyze(new byte[]{1}));
        boolean interrupted = Thread.interrupted(); // 단언 전에 해제해 다른 테스트에 번지지 않게 한다

        assertThat(failure).isInstanceOf(OcrException.class).hasMessageContaining("중단");
        assertThat(interrupted).isTrue();
        mockServer.verify(); // 1회만 호출
    }

    @Test
    @DisplayName("실패 종류가 섞이면 마지막 실패의 사유로 알린다")
    void analyze_reports_last_failure_reason() {
        expectResponses(withStatus(HttpStatus.SERVICE_UNAVAILABLE), withSuccess(envelope("order-tables-duplicate-buy"), MediaType.APPLICATION_JSON),
                withSuccess(envelope("invalid-comma"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .hasMessageStartingWith("Gemini JSON 파싱 실패: ");

        mockServer.reset();
        expectResponses(withSuccess(envelope("invalid-comma"), MediaType.APPLICATION_JSON),
                withSuccess(envelope("order-tables-duplicate-buy"), MediaType.APPLICATION_JSON), withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .hasMessage("Gemini API 503 오류 3회 재시도 후 실패")
                .hasNoCause();
    }

    @Test
    @DisplayName("보유 누락 의심 결과가 두 번 나온 뒤 마지막 시도가 실패하면 나중 의심 결과를 쓴다")
    void analyze_uses_latest_suspicious_result_when_last_attempt_fails() {
        expectResponses(withSuccess(envelope("sell-holdings-missing"), MediaType.APPLICATION_JSON),
                withSuccess(envelope("sell-holdings-missing-second"), MediaType.APPLICATION_JSON),
                withSuccess(envelope("invalid-comma"), MediaType.APPLICATION_JSON));

        var result = adapter.analyze(new byte[]{1}).order();

        assertThat(result.sellOrders()).singleElement()
                .satisfies(order -> assertThat(order.price()).isEqualByComparingTo("153.10"));
        mockServer.verify();
    }

    @Test
    @Timeout(10)
    @DisplayName("파싱·표 구조 오류는 기다리지 않고 바로 다시 요청한다")
    void analyze_retries_format_errors_without_delay() {
        adapter = adapterWith(Duration.ofMinutes(1));
        expectResponses(withSuccess(envelope("invalid-comma"), MediaType.APPLICATION_JSON),
                withSuccess(envelope("order-tables-duplicate-buy"), MediaType.APPLICATION_JSON),
                withSuccess(envelope("sell-holdings-present"), MediaType.APPLICATION_JSON));

        assertThat(adapter.analyze(new byte[]{1}).order().holdings()).isEqualTo(35);
        mockServer.verify();
    }

    @Test
    @DisplayName("현사이클 시작 금액이 추정치와 크게 어긋나면 재요청 없이 검증 실패로 막는다")
    void analyze_rejects_implausible_cycle_start() {
        expectResponses(withSuccess(envelope("cycle-start-implausible"), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrValidationException.class)
                .hasMessageStartingWith("OCR 결과 검증 실패(알림·KISTA 전송 보류): OCR current_cycle_start 이상치 의심: current_cycle_start=143467.67");

        mockServer.verify();
    }

    @Test
    @DisplayName("보유 수량 누락 의심 결과는 금액 이상으로 던지지 않고 도메인 검증에 맡긴다 — 진짜 원인이 가려지지 않게")
    void analyze_leaves_missing_holdings_to_domain_validation() {
        for (int i = 0; i < 3; i++) {
            expectResponses(withSuccess(envelope("cycle-start-implausible-sell-without-holdings"), MediaType.APPLICATION_JSON));
        }

        var order = adapter.analyze(new byte[]{1}).order();

        assertThatThrownBy(order::requireSubmittable).hasMessageContaining("holdings=0인데 SELL");
    }

    @ParameterizedTest
    @CsvSource({
            "잔금 $, 현사이클 시작 14533.60 중 12598.68",
            "기타, 평단 127.458" // 잔금을 못 읽어 금액으로 확인할 수 없는 표
    })
    @DisplayName("평단은 읽었는데 보유 수량을 못 읽었으면 매도 주문이 없어도 재요청한 뒤 막는다")
    void analyze_rejects_lost_holdings_with_avg_price(String cashLabel, String evidence) {
        for (int i = 0; i < 3; i++) {
            expectResponses(withSuccess(envelopeText(LOST_HOLDINGS.replace("잔금 $", cashLabel)), MediaType.APPLICATION_JSON));
        }

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrValidationException.class)
                .hasMessageContaining("보유 수량").hasMessageContaining(evidence);

        mockServer.verify();
    }

    @Test
    @DisplayName("보유 수량을 0으로 잘못 읽었어도 평단이 있으면 재요청해 완전한 응답을 쓴다")
    void analyze_retries_zero_holdings_with_avg_price() {
        String zero = LOST_HOLDINGS.replace("\"holding_qty\":null", "\"holding_qty\":0");
        String complete = LOST_HOLDINGS.replace("\"holding_qty\":null", "\"holding_qty\":91");
        expectResponses(withSuccess(envelopeText(zero), MediaType.APPLICATION_JSON),
                withSuccess(envelopeText(complete), MediaType.APPLICATION_JSON));

        assertThat(adapter.analyze(new byte[]{1}).order().holdings()).isEqualTo(91);
        mockServer.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.458", "null"})
    @DisplayName("잔금이 현사이클 자금과 같으면 평단 칸이 남아 있어도 보유 0으로 받는다")
    void analyze_accepts_zero_holdings_when_cash_explains_all_capital(String avgPrice) {
        // 잔금 13533.60 = 현사이클 시작 14533.60 + 실현수익 -1000 — 주식으로 들고 있는 돈이 없다
        expectResponses(withSuccess(envelopeText(zeroHoldings(avgPrice, "13533.60")), MediaType.APPLICATION_JSON));

        var reading = adapter.analyze(new byte[]{1});

        assertThat(reading.order().holdings()).isZero();
        reading.order().requireSubmittable();
        mockServer.verify();
        assertThat(reading.warnings()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "127.458, 13406.14", // 1주만 남은 표 — 잔금 차이가 자금의 1%도 안 된다
            "null, 5000", // 보유를 0으로 읽으면 프롬프트 지시대로 평단도 null로 온다
            "null, 13006.14"
    })
    @DisplayName("보유 0인데 잔금이 현사이클 자금보다 적으면 보유 수량을 놓친 것으로 보고 막는다")
    void analyze_rejects_zero_holdings_when_cash_is_short(String avgPrice, String cash) {
        for (int i = 0; i < 3; i++) {
            expectResponses(withSuccess(envelopeText(zeroHoldings(avgPrice, cash)), MediaType.APPLICATION_JSON));
        }

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("보유 수량");
        mockServer.verify();
    }

    @Test
    @DisplayName("보유 누락 의심 뒤 재요청이 실패로 끝나도 보유 누락을 사유로 막는다")
    void analyze_rejects_lost_holdings_when_later_attempts_fail() {
        expectResponses(withSuccess(envelopeText(LOST_HOLDINGS), MediaType.APPLICATION_JSON),
                withStatus(HttpStatus.SERVICE_UNAVAILABLE),
                withSuccess(envelope("invalid-comma"), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("보유 수량");
        mockServer.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"14533.60", "1453.36"}) // 정상 금액, 금액 검사에도 걸리는 1/10 금액
    @DisplayName("평단을 못 읽어 전송이 막히면 금액 경고 없이 평단을 사유로 남긴다")
    void analyze_leaves_missing_avg_price_to_domain_validation(String cycleStart) {
        String noAvgPrice = OcrFixtures.load("cycle-start-basis-without-avg-price").replace("14533.60", cycleStart);
        for (int i = 0; i < 3; i++) {
            expectResponses(withSuccess(envelopeText(withRealizedPnl(noAvgPrice)), MediaType.APPLICATION_JSON));
        }

        var order = adapter.analyze(new byte[]{1}).order();

        // 경고를 보내지 않는 쪽은 TradingPipeline이 검증에 걸린 결과의 경고를 알리지 않는 것으로 지킨다
        assertThatThrownBy(order::requireSubmittable).hasMessageContaining("평단");
        mockServer.verify();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "\"avg_price\":131.782        | \"avg_price\":null",
            "\"current_cycle_start\":5000 | \"current_cycle_start\":null",
            "\"current_cycle_realized_pnl\":0 | \"current_cycle_realized_pnl\":null",
            "\"qty\":7                    | \"qty\":null"
    })
    @DisplayName("보낼 수 없는 판독이면 이유와 무관하게 재요청해 완전한 응답을 쓴다")
    void analyze_retries_reading_that_fails_domain_validation(String read, String lost) {
        String incomplete = COMPLETE.replace(read, lost);
        assertThat(incomplete).isNotEqualTo(COMPLETE); // 표본이 바뀌어 치환이 빗나가면 바로 드러나게
        expectResponses(withSuccess(envelopeText(incomplete), MediaType.APPLICATION_JSON),
                withSuccess(envelopeText(COMPLETE), MediaType.APPLICATION_JSON));

        var order = adapter.analyze(new byte[]{1}).order();

        order.requireSubmittable();
        assertThat(order.avgPrice()).isEqualByComparingTo("131.782");
        mockServer.verify();
    }

    @Test
    @DisplayName("검증에 걸린 판독이 3회 이어지면 더 부르지 않고 마지막 결과를 돌려줘 도메인 검증이 막게 한다")
    void analyze_returns_last_defective_reading_after_three_attempts() {
        for (int i = 0; i < 3; i++) {
            expectResponses(withSuccess(envelopeText(COMPLETE.replace("\"current_cycle_realized_pnl\":0", "\"current_cycle_realized_pnl\":null")),
                    MediaType.APPLICATION_JSON));
        }

        var order = adapter.analyze(new byte[]{1}).order();

        assertThatThrownBy(order::requireSubmittable)
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("실현손익을 읽지 못했습니다");
        mockServer.verify();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "행이 사라짐     | {\"price\":160,\"qty\":null}]  | {\"price\":null,\"qty\":null}]",
            "가격이 달라짐   | {\"price\":160,\"qty\":null}]  | {\"price\":166,\"qty\":3}]"
    })
    @DisplayName("다시 읽은 주문 행이 앞 판독과 어긋나면 채택하지 않고 처음 사유로 막는다")
    void analyze_rejects_reread_that_contradicts_order_rows(String name, String first, String second) {
        String row = "{\"price\":152.95,\"qty\":7}]";
        String kept = "{\"price\":152.95,\"qty\":7},";
        expectResponses(withSuccess(envelopeText(COMPLETE.replace(row, kept + first)), MediaType.APPLICATION_JSON),
                withSuccess(envelopeText(COMPLETE.replace(row, kept + second)), MediaType.APPLICATION_JSON),
                withSuccess(envelopeText(COMPLETE.replace(row, kept + second)), MediaType.APPLICATION_JSON));

        var order = adapter.analyze(new byte[]{1}).order();

        assertThatThrownBy(order::requireSubmittable).hasMessageContaining("가격·수량을 읽지 못한 주문 행");
        mockServer.verify();
    }

    @Test
    @DisplayName("앞에서 읽은 보유 수량이 다시 읽을 때 사라지면 보유 0으로 보내지 않는다")
    void analyze_rejects_reread_that_loses_holdings() {
        String noSell = COMPLETE.replace("{\"price\":152.95,\"qty\":7}", "").replace("131.782", "null");
        expectResponses(withSuccess(envelopeText(noSell), MediaType.APPLICATION_JSON));
        for (int i = 0; i < 2; i++) {
            expectResponses(withSuccess(envelopeText(noSell.replace("\"holding_qty\":35", "\"holding_qty\":null")), MediaType.APPLICATION_JSON));
        }

        var order = adapter.analyze(new byte[]{1}).order();

        assertThatThrownBy(order::requireSubmittable).hasMessageContaining("보유 35주인데 평단이 없거나");
        mockServer.verify();
    }

    @ParameterizedTest
    @CsvSource({
            "평단이 사라짐, 127.458, 기타, 기타",
            "잔금이 사라짐, null, 잔금 $, 기타"
    })
    @DisplayName("보유를 놓쳤다는 증거가 다시 읽을 때 사라져도 보유 0으로 보내지 않는다")
    void analyze_rejects_reread_that_loses_evidence_of_holdings(String name, String avgPrice, String cashLabel, String rereadCashLabel) {
        String first = zeroHoldings(avgPrice, "5000").replace("잔금 $", cashLabel);
        String reread = zeroHoldings("null", "5000").replace("잔금 $", rereadCashLabel);
        expectResponses(withSuccess(envelopeText(first), MediaType.APPLICATION_JSON),
                withSuccess(envelopeText(reread), MediaType.APPLICATION_JSON),
                withSuccess(envelopeText(reread), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("보유 수량");
        mockServer.verify();
    }

    @Test
    @DisplayName("어긋난 판독 다음에 앞 판독과 맞는 완전한 응답이 오면 그 응답을 쓴다")
    void analyze_accepts_consistent_reading_after_contradiction() {
        expectResponses(withSuccess(envelopeText(COMPLETE.replace("131.782", "null")), MediaType.APPLICATION_JSON),
                withSuccess(envelopeText(COMPLETE.replace("\"current_cycle_start\":5000", "\"current_cycle_start\":6000")), MediaType.APPLICATION_JSON),
                withSuccess(envelopeText(COMPLETE), MediaType.APPLICATION_JSON));

        assertThat(adapter.analyze(new byte[]{1}).order().currentCycleStart()).isEqualByComparingTo("5000");
        mockServer.verify();
    }

    @Test
    @DisplayName("값을 놓친 판독 뒤의 재요청이 503·파싱 오류로 끝나면 놓친 값을 사유로 막는다")
    void analyze_keeps_defect_reason_when_later_attempts_fail() {
        expectResponses(withSuccess(envelopeText(COMPLETE.replace("131.782", "null")), MediaType.APPLICATION_JSON),
                withStatus(HttpStatus.SERVICE_UNAVAILABLE),
                withSuccess(envelope("invalid-comma"), MediaType.APPLICATION_JSON));

        var order = adapter.analyze(new byte[]{1}).order();

        assertThatThrownBy(order::requireSubmittable).hasMessageContaining("평단이 없거나");
        mockServer.verify();
    }

    @Test
    @DisplayName("값을 놓친 판독 뒤에 금액 이상인 판독이 오면 더 부르지 않고 금액을 사유로 막는다")
    void analyze_rejects_implausible_cycle_start_after_defect() {
        String implausible = OcrFixtures.load("cycle-start-implausible");
        expectResponses(withSuccess(envelopeText(implausible.replace("127.458", "null")), MediaType.APPLICATION_JSON),
                withSuccess(envelopeText(implausible), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.analyze(new byte[]{1}))
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("이상치 의심");
        mockServer.verify();
    }

    // 현사이클 시작 14533.60, 실현수익 -1000에 보유 0으로 읽힌 응답
    private static String zeroHoldings(String avgPrice, String cash) {
        return LOST_HOLDINGS.replace("\"holding_qty\":null", "\"holding_qty\":0")
                .replace("\"current_cycle_realized_pnl\":0", "\"current_cycle_realized_pnl\":-1000")
                .replace("127.458", avgPrice).replace("1934.92", cash);
    }

    private static String withRealizedPnl(String responseText) {
        return responseText.replace("\"season_start_capital\"", "\"current_cycle_realized_pnl\":0,\"season_start_capital\"");
    }

    private void expectResponses(ResponseCreator... responses) {
        for (var response : responses) {
            mockServer.expect(requestTo(GEMINI_ENDPOINT)).andRespond(response);
        }
    }
}
