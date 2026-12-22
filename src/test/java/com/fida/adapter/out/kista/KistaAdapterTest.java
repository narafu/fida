package com.fida.adapter.out.kista;

import com.fida.domain.exception.KistaException;
import com.fida.domain.model.KistaSendResult;
import com.fida.domain.model.OrderItem;
import com.fida.domain.model.ParsedOrder;
import com.fida.domain.model.ScrapedPost;
import com.fida.domain.model.TradingRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("KistaAdapter 테스트")
class KistaAdapterTest {

    private static final String KISTA_URL = "http://kista-server";
    private static final String EXPECTED_URL = KISTA_URL + "/api/internal/fida-orders";
    private static final LocalDate TRADE_DATE = LocalDate.of(2024, 1, 15);

    private static final String FAILURE_PREFIX = "KISTA 전송 실패 tradeDate=2024-01-15: ";

    static final UUID SAVED_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    // 요청 바디 역직렬화용 — 실제 전송 JSON을 FidaOrderRequest로 되읽어 매핑을 검증
    private static final JsonMapper JSON = new JsonMapper();

    private MockRestServiceServer mockServer;
    private KistaAdapter adapter;
    private String sentBody; // 마지막으로 전송된 요청 JSON

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        adapter = new KistaAdapter(builder.build());
        ReflectionTestUtils.setField(adapter, "baseUrl", KISTA_URL);
        ReflectionTestUtils.setField(adapter, "internalApiToken", "test-token");
    }

    // 기본 응답은 저장 ID만 — 요청 바디를 보관해 테스트에서 검증
    private void expectSuccess() {
        mockServer.expect(requestTo(EXPECTED_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> sentBody = ((MockClientHttpRequest) request).getBodyAsString())
                .andRespond(withSuccess("{\"id\":\"" + SAVED_ID + "\"}", MediaType.APPLICATION_JSON));
    }

    private static final BigDecimal DEFAULT_CYCLE_START = new BigDecimal("1000");

    private TradingRecord recordWith(List<OrderItem> buy, List<OrderItem> sell) {
        return recordWith(buy, sell, DEFAULT_CYCLE_START, null, null, 0);
    }

    private TradingRecord recordWith(List<OrderItem> buy, List<OrderItem> sell,
                                     BigDecimal cycleStart, BigDecimal realizedPnl,
                                     BigDecimal avgPrice, int holdings) {
        var post = new ScrapedPost("제목", TRADE_DATE, "https://example.com", new byte[0]);
        var order = new ParsedOrder(buy, sell, cycleStart, realizedPnl, avgPrice, holdings);
        return TradingRecord.of(post, order);
    }

    private FidaOrderRequest capturedRequest() {
        mockServer.verify(); // 정확히 1회 POST
        return JSON.readValue(sentBody, FidaOrderRequest.class);
    }

    @Test
    @DisplayName("항상 /api/internal/fida-orders에 1회 POST한다")
    void sendOrders_posts_exactly_once_to_fida_endpoint() {
        expectSuccess();
        adapter.sendOrders(recordWith(List.of(), List.of()));
        capturedRequest();
    }

    @Test
    @DisplayName("KISTA 응답의 id를 반환한다")
    void sendOrders_returns_saved_id_from_response() {
        expectSuccess();
        var result = adapter.sendOrders(recordWith(List.of(), List.of()));
        assertThat(result).isEqualTo(new KistaSendResult.Saved(SAVED_ID));
    }

    @Test
    @DisplayName("ticker는 SOXL, tradeDate는 TradingRecord.date()가 된다")
    void sendOrders_maps_ticker_and_tradeDate() {
        expectSuccess();
        adapter.sendOrders(recordWith(List.of(), List.of()));
        var req = capturedRequest();
        assertThat(req.ticker()).isEqualTo("SOXL");
        assertThat(req.tradeDate()).isEqualTo(TRADE_DATE);
    }

    @Test
    @DisplayName("매수 주문은 BUY, 매도 주문은 SELL direction으로 orders에 포함된다")
    void sendOrders_maps_buy_and_sell_to_orders_with_correct_direction() {
        var buy = OrderItem.of(new BigDecimal("10.50"), "3");
        var sell = OrderItem.of(new BigDecimal("20.00"), "5");

        expectSuccess();
        adapter.sendOrders(recordWith(List.of(buy), List.of(sell), DEFAULT_CYCLE_START, null, new BigDecimal("15.00"), 5));
        var req = capturedRequest();

        assertThat(req.orders()).hasSize(2);
        assertThat(req.orders().get(0).direction()).isEqualTo(KistaOrder.OrderDirection.BUY);
        assertThat(req.orders().get(0).price()).isEqualByComparingTo("10.50");
        assertThat(req.orders().get(0).quantity()).isEqualTo(3);
        assertThat(req.orders().get(1).direction()).isEqualTo(KistaOrder.OrderDirection.SELL);
        assertThat(req.orders().get(1).price()).isEqualByComparingTo("20.00");
        assertThat(req.orders().get(1).quantity()).isEqualTo(5);
    }

    @Test
    @DisplayName("orders 배열은 BUY가 먼저, SELL이 나중 순서다")
    void sendOrders_buy_orders_precede_sell_orders() {
        var buy1 = OrderItem.of(new BigDecimal("10.00"), "1");
        var buy2 = OrderItem.of(new BigDecimal("11.00"), "2");
        var sell = OrderItem.of(new BigDecimal("12.00"), "3");

        expectSuccess();
        adapter.sendOrders(recordWith(List.of(buy1, buy2), List.of(sell), DEFAULT_CYCLE_START, null, new BigDecimal("11.50"), 3));
        var req = capturedRequest();

        assertThat(req.orders()).hasSize(3);
        assertThat(req.orders().get(0).direction()).isEqualTo(KistaOrder.OrderDirection.BUY);
        assertThat(req.orders().get(1).direction()).isEqualTo(KistaOrder.OrderDirection.BUY);
        assertThat(req.orders().get(2).direction()).isEqualTo(KistaOrder.OrderDirection.SELL);
    }

    @Test
    @DisplayName("qty가 \"ALL\"이면 quantity=null이 된다")
    void sendOrders_qty_jeonbu_becomes_null() {
        var jeonbu = OrderItem.of(new BigDecimal("15.00"), "ALL");

        expectSuccess();
        adapter.sendOrders(recordWith(List.of(jeonbu), List.of()));
        var req = capturedRequest();

        assertThat(req.orders().get(0).quantity()).isNull();
    }

    @Test
    @DisplayName("currentCycleRealizedPnl이 null이면 ZERO로 fallback된다")
    void sendOrders_null_realized_pnl_falls_back_to_zero() {
        expectSuccess();
        adapter.sendOrders(recordWith(List.of(), List.of(), DEFAULT_CYCLE_START, null, null, 0));
        var req = capturedRequest();
        assertThat(req.currentCycleRealizedPnl()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("currentCycleStart, realizedPnl, avgPrice, holdings가 올바르게 매핑된다")
    void sendOrders_maps_cycle_and_holding_fields() {
        var cycleStart = new BigDecimal("1000");
        var realizedPnl = new BigDecimal("-200");
        var avgPrice = new BigDecimal("72.50");

        expectSuccess();
        adapter.sendOrders(recordWith(List.of(), List.of(), cycleStart, realizedPnl, avgPrice, 150));
        var req = capturedRequest();

        assertThat(req.currentCycleStart()).isEqualByComparingTo(cycleStart);
        assertThat(req.currentCycleRealizedPnl()).isEqualByComparingTo(realizedPnl);
        assertThat(req.avgPrice()).isEqualByComparingTo(avgPrice);
        assertThat(req.holdings()).isEqualTo(150);
    }

    @Test
    @DisplayName("orders가 비어 있어도 1회 POST하고 orders 리스트는 비어 있다")
    void sendOrders_posts_once_even_with_empty_orders() {
        expectSuccess();
        adapter.sendOrders(recordWith(List.of(), List.of()));
        var req = capturedRequest();
        assertThat(req.orders()).isEmpty();
    }

    @Test
    @DisplayName("응답 바디가 비어 있으면 KistaException을 던진다")
    void sendOrders_throws_when_response_is_null() {
        mockServer.expect(requestTo(EXPECTED_URL)).andRespond(withSuccess());

        assertThatThrownBy(() -> adapter.sendOrders(recordWith(List.of(), List.of())))
                .isInstanceOf(KistaException.class)
                .hasMessage(FAILURE_PREFIX + "KISTA 응답에 id가 없습니다");
    }

    @Test
    @DisplayName("응답 id가 null이면 KistaException을 던진다")
    void sendOrders_throws_when_response_id_is_null() {
        mockServer.expect(requestTo(EXPECTED_URL)).andRespond(withSuccess("{\"id\":null}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.sendOrders(recordWith(List.of(), List.of())))
                .isInstanceOf(KistaException.class)
                .hasMessage(FAILURE_PREFIX + "KISTA 응답에 id가 없습니다");
    }

    @Test
    @DisplayName("KISTA 전체 응답 JSON에서 id만 읽고 나머지 필드는 무시한다")
    void kistaOrderResponse_reads_only_id_from_full_body() throws Exception {
        var json = """
                {"id":"%s","releaseDate":"2024-01-15","tradeDate":"2024-01-15","ticker":"SOXL",
                 "currentCycleStart":1000,"currentCycleRealizedPnl":0,"avgPrice":10.5,"holdings":3,
                 "orders":[{"orderType":"LIMIT","direction":"BUY","quantity":1,"price":10.5}]}
                """.formatted(SAVED_ID);

        // RestClient 컨버터와 같은 Boot 기본 설정(unknown 프로퍼티 무시)으로 역직렬화
        var mapper = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

        assertThat(mapper.readValue(json, KistaOrderResponse.class).id()).isEqualTo(SAVED_ID);
    }

    @Test
    @DisplayName("요청 JSON은 X-Internal-Token 헤더와 함께 KISTA 계약 필드명·형식(날짜 ISO 문자열)으로 나간다")
    void sendOrders_sends_contract_json_with_internal_token() {
        mockServer.expect(requestTo(EXPECTED_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Token", "test-token"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"tradeDate":"2024-01-15","ticker":"SOXL","currentCycleStart":1000,
                         "currentCycleRealizedPnl":0,"avgPrice":15.00,"holdings":5,
                         "orders":[{"orderType":"LIMIT","direction":"BUY","quantity":3,"price":10.50},
                                   {"orderType":"LIMIT","direction":"SELL","quantity":null,"price":20.00}]}
                        """, JsonCompareMode.STRICT))
                .andRespond(withSuccess("{\"id\":\"" + SAVED_ID + "\"}", MediaType.APPLICATION_JSON));

        adapter.sendOrders(recordWith(List.of(OrderItem.of(new BigDecimal("10.50"), "3")),
                List.of(OrderItem.of(new BigDecimal("20.00"), "ALL")), DEFAULT_CYCLE_START, null, new BigDecimal("15.00"), 5));

        mockServer.verify();
    }

    @Test
    @DisplayName("KISTA 409는 실패가 아니라 AlreadyStored 결과로 바꾼다")
    void sendOrders_maps_conflict_to_already_stored() {
        mockServer.expect(requestTo(EXPECTED_URL)).andRespond(withStatus(HttpStatus.CONFLICT));

        var result = adapter.sendOrders(recordWith(List.of(), List.of()));

        assertThat(result).isEqualTo(new KistaSendResult.AlreadyStored());
        mockServer.verify();
    }

    @Test
    @DisplayName("409 외 4xx·5xx·연결 실패는 원인을 보존한 KistaException으로 바꾼다")
    void sendOrders_converts_other_failures_to_kistaException() {
        assertKistaFailure(withStatus(HttpStatus.BAD_REQUEST), HttpClientErrorException.BadRequest.class);
        assertKistaFailure(withStatus(HttpStatus.UNPROCESSABLE_CONTENT), HttpClientErrorException.class);
        assertKistaFailure(withServerError(), HttpServerErrorException.class);
        assertKistaFailure(withException(new IOException("Read timed out")), ResourceAccessException.class);
    }

    private void assertKistaFailure(ResponseCreator response, Class<? extends Throwable> cause) {
        mockServer.reset();
        mockServer.expect(requestTo(EXPECTED_URL)).andRespond(response);

        assertThatThrownBy(() -> adapter.sendOrders(recordWith(List.of(), List.of())))
                .isInstanceOf(KistaException.class)
                .hasCauseInstanceOf(cause)
                .satisfies(e -> assertThat(e).hasMessage(FAILURE_PREFIX + e.getCause().getMessage()));
    }
}
