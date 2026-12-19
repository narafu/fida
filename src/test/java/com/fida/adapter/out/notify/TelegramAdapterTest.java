package com.fida.adapter.out.notify;

import com.fida.domain.exception.ScraperException;
import com.fida.domain.exception.NotifyException;
import com.fida.domain.model.OrderItem;
import com.fida.domain.model.ParsedOrder;
import com.fida.domain.model.ScrapedPost;
import com.fida.domain.model.TradingRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("TelegramAdapter 테스트")
class TelegramAdapterTest {

    private static final String BOT_TOKEN = "test-token";
    private static final String CHAT_ID = "123456";
    private static final String API_URL = "https://api.telegram.org/bot" + BOT_TOKEN + "/sendMessage";

    private MockRestServiceServer mockServer;
    private TelegramAdapter adapter;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        adapter = new TelegramAdapter(builder.build());
        ReflectionTestUtils.setField(adapter, "botToken", BOT_TOKEN);
        ReflectionTestUtils.setField(adapter, "chatId", CHAT_ID);
    }

    private TradingRecord recordWith(ParsedOrder order) {
        ScrapedPost post = new ScrapedPost("매매표", LocalDate.of(2024, 1, 15), "https://fanding.kr/1", List.of());
        return TradingRecord.of(post, order);
    }

    @Test
    @DisplayName("매수·매도·현사이클시작·평단·보유개수가 포함된 메시지가 생성된다")
    void buildMessage_includes_all_fields() {
        ParsedOrder order = new ParsedOrder(
                List.of(OrderItem.of(new BigDecimal("75000"), "100")),
                List.of(OrderItem.of(new BigDecimal("80000"), "50")),
                new BigDecimal("1000000"),
                null,
                new BigDecimal("72000"),
                200
        );
        TradingRecord record = recordWith(order);

        String msg = adapter.buildMessage(record);

        assertThat(msg).contains("✅ Fanding 자동 입력 완료");
        assertThat(msg).contains("📅 2024-01-15");
        assertThat(msg).contains("📈 매수:");
        assertThat(msg).contains("  1. $75000 × 100");
        assertThat(msg).contains("📉 매도:");
        assertThat(msg).contains("  1. $80000 × 50");
        assertThat(msg).contains("💵 현사이클 시작: $1000000");
        assertThat(msg).contains("📊 평단: $72000 | 보유: 200개");
    }

    @Test
    @DisplayName("수량 ALL은 '전부'로 변환된다")
    void buildMessage_qty_ALL_becomes_전부() {
        ParsedOrder order = new ParsedOrder(
                List.of(),
                List.of(OrderItem.of(new BigDecimal("80000"), "ALL")),
                null, null, null, 0
        );
        String msg = adapter.buildMessage(recordWith(order));

        assertThat(msg).contains("  1. $80000 × 전부");
    }

    @Test
    @DisplayName("매수·매도 주문이 없으면 '없음'이 표시된다")
    void buildMessage_empty_orders_show_없음() {
        ParsedOrder order = new ParsedOrder(List.of(), List.of(), null, null, null, 0);
        String msg = adapter.buildMessage(recordWith(order));

        assertThat(msg).contains("📈 매수:\n  없음");
        assertThat(msg).contains("📉 매도:\n  없음");
    }

    @Test
    @DisplayName("현사이클시작·평단이 null이면 '-'로 표시된다")
    void buildMessage_null_summary_shows_dash() {
        ParsedOrder order = new ParsedOrder(List.of(), List.of(), null, null, null, 0);
        String msg = adapter.buildMessage(recordWith(order));

        assertThat(msg).contains("💵 현사이클 시작: $-");
        assertThat(msg).contains("📊 평단: $- |");
    }

    @Test
    @DisplayName("price가 null인 OrderItem은 메시지에서 제외된다")
    void buildMessage_null_price_items_filtered() {
        ParsedOrder order = new ParsedOrder(
                List.of(OrderItem.of(null, null), OrderItem.of(new BigDecimal("75000"), "100")),
                List.of(),
                null, null, null, 0
        );
        String msg = adapter.buildMessage(recordWith(order));

        assertThat(msg).contains("  1. $75000 × 100");
        assertThat(msg).doesNotContain("  2.");
    }

    @Test
    @DisplayName("notify 호출 시 Telegram API에 POST 요청을 보낸다")
    void notify_posts_to_telegram_api() {
        mockServer.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        ParsedOrder order = new ParsedOrder(List.of(), List.of(), null, null, null, 0);
        adapter.notify(recordWith(order));

        mockServer.verify();
    }

    @Test
    @DisplayName("notifyKistaSuccess는 '✅ KISTA 전송 완료' 메시지를 Telegram API에 전송한다")
    void notifyKistaSuccess_sends_success_message() {
        mockServer.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("KISTA 저장 완료")))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        ParsedOrder order = new ParsedOrder(
                List.of(OrderItem.of(new BigDecimal("10.00"), "1")),
                List.of(),
                null, null, null, 0
        );
        adapter.notifyKistaSuccess(recordWith(order), java.util.UUID.randomUUID());

        mockServer.verify();
    }

    @Test
    @DisplayName("notifyKistaAlreadyStored는 KISTA에 처음 값이 남아 시트와 다를 수 있다는 경고를 보낸다")
    void notifyKistaAlreadyStored_sends_warning_message() {
        mockServer.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("KISTA 주문 중복 (409)")))
                .andExpect(content().string(containsString("KISTA에는 처음 보낸 값이 남아 있고 시트와 다를 수 있습니다")))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        adapter.notifyKistaAlreadyStored(recordWith(new ParsedOrder(List.of(), List.of(), null, null, null, 0)));

        mockServer.verify();
    }

    @Test
    @DisplayName("notifyApplicationFailure에서 cause.getMessage()가 null이면 '알 수 없는 오류'를 표시한다")
    void notifyApplicationFailure_uses_fallback_when_cause_message_is_null() {
        mockServer.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("알 수 없는 오류")))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        adapter.notifyApplicationFailure("FIDA scheduler", new RuntimeException((String) null));

        mockServer.verify();
    }

    @Test
    @DisplayName("notifyApplicationFailure는 suppressed 실패(예: 시트 실패 뒤의 KISTA 실패)도 함께 알린다")
    void notifyApplicationFailure_includes_suppressed_failures() {
        mockServer.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("시트 기록 실패")))
                .andExpect(content().string(containsString("추가 실패: KISTA 전송 실패")))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));
        var sheetFailure = new RuntimeException("시트 기록 실패");
        sheetFailure.addSuppressed(new RuntimeException("KISTA 전송 실패 tradeDate=2026-12-15: Read timed out"));

        adapter.notifyApplicationFailure("FIDA scheduler", sheetFailure);

        mockServer.verify();
    }

    @Test
    @DisplayName("notifyApplicationFailure는 단계명과 사유를 Telegram API에 전송한다")
    void notifyApplicationFailure_sends_stage_and_reason() {
        mockServer.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("FIDA 실행 실패")))
                .andExpect(content().string(containsString("스크래핑")))
                .andExpect(content().string(containsString("로그인 실패")))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        adapter.notifyApplicationFailure("스크래핑", new RuntimeException("로그인 실패"));

        mockServer.verify();
    }

    @Test
    @DisplayName("notifyApplicationFailure는 긴 메시지를 180자로 잘라도 맨 앞의 요약은 남긴다")
    void notifyApplicationFailure_keeps_summary_when_long_message_is_truncated() {
        var detail = "playwright-server 호출 실패: 500 INTERNAL_SERVER_ERROR body=" + "x".repeat(300);
        mockServer.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("FIDA 실행 실패")))
                .andExpect(content().string(containsString("브라우저 실행 실패 (Chromium/Puppeteer): playwright-server")))
                .andExpect(content().string(containsString("x...")))
                .andExpect(content().string(not(containsString("x".repeat(200)))))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        adapter.notifyApplicationFailure("FIDA one-shot",
                new ScraperException("브라우저 실행 실패 (Chromium/Puppeteer): " + detail));

        mockServer.verify();
    }

    @Test
    @DisplayName("예외 종류와 상관없이 메시지 원문을 사유로 보낸다")
    void notifyApplicationFailure_uses_message_as_is() {
        mockServer.expect(requestTo(API_URL))
                .andExpect(content().string(containsString("KISTA 전송 실패: 429 Too Many Requests")))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        adapter.notifyApplicationFailure("FIDA scheduler", new RuntimeException("KISTA 전송 실패: 429 Too Many Requests"));

        mockServer.verify();
    }

    @Test
    @DisplayName("OCR 검증 경고 메시지를 전송한다")
    void notifyOcrWarning_sends_warning_message() {
        mockServer.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("OCR 검증 경고")))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        adapter.notifyOcrWarning("current_cycle_start 혼동 의심");

        mockServer.verify();
    }

    @Test
    @DisplayName("시트 기록 경고 메시지를 전송한다")
    void notifySheetWarning_sends_warning_message() {
        mockServer.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("시트 기록 경고")))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        adapter.notifySheetWarning("매수 4줄 중 3줄만 기록됨");

        mockServer.verify();
    }

    @Test
    @DisplayName("전송 실패 시 예외 메시지에서 봇 토큰을 가리고 원인 체인을 남기지 않는다")
    void sendFailure_masks_bot_token() {
        mockServer.expect(requestTo(API_URL))
                .andRespond(request -> { throw new ResourceAccessException("I/O error on POST request for \"" + API_URL + "\""); });

        var record = recordWith(new ParsedOrder(List.of(), List.of(), new BigDecimal("1000"), null, null, 0));
        assertThatThrownBy(() -> adapter.notify(record))
                .isInstanceOf(NotifyException.class)
                .hasNoCause()
                .message().doesNotContain(BOT_TOKEN).contains("***");
    }

    @Test
    @DisplayName("부가 알림은 전송 실패해도 예외를 던지지 않는다")
    void sideChannelNotifications_never_throw() {
        mockServer.expect(ExpectedCount.manyTimes(), requestTo(API_URL))
                .andRespond(request -> { throw new ResourceAccessException("I/O error"); });

        assertThatCode(() -> {
            adapter.notifyApplicationFailure("stage", new RuntimeException("x"));
            adapter.notifyOcrWarning("경고");
            adapter.notifySheetWarning("경고");
        }).doesNotThrowAnyException();
    }
}
