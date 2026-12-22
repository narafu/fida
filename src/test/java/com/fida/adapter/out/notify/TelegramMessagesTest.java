package com.fida.adapter.out.notify;

import com.fida.domain.model.OrderItem;
import com.fida.domain.model.ParsedOrder;
import com.fida.domain.model.ScrapedPost;
import com.fida.domain.model.TradingRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("TelegramMessages 테스트")
class TelegramMessagesTest {

    private static TradingRecord recordWith(ParsedOrder order) {
        ScrapedPost post = new ScrapedPost("매매표", LocalDate.of(2024, 1, 15), "https://fanding.kr/1", new byte[0]);
        return TradingRecord.of(post, order);
    }

    @Test
    @DisplayName("매수·매도·현사이클시작·평단·보유개수가 포함된 메시지가 생성된다")
    void tradingRecord_includes_all_fields() {
        ParsedOrder order = new ParsedOrder(
                List.of(OrderItem.of(new BigDecimal("75000"), "100")),
                List.of(OrderItem.of(new BigDecimal("80000"), "50")),
                new BigDecimal("1000000"),
                null,
                new BigDecimal("72000"),
                200
        );
        TradingRecord record = recordWith(order);

        String msg = TelegramMessages.tradingRecord(record);

        assertThat(msg).contains("✅ Fanding 매매표 판독 완료");
        assertThat(msg).contains("📅 2024-01-15");
        assertThat(msg).contains("📈 매수:");
        assertThat(msg).contains("  1. $75000 × 100");
        assertThat(msg).contains("📉 매도:");
        assertThat(msg).contains("  1. $80000 × 50");
        assertThat(msg).contains("💵 현사이클 시작: $1000000");
        assertThat(msg).contains("📊 평단: $72000 | 보유: 200개");
    }

    @Test
    @DisplayName("매매 알림 전문이 글자 단위로 고정된 형식이다")
    void tradingRecord_full_text() {
        var order = new ParsedOrder(
                List.of(OrderItem.of(new BigDecimal("27.10"), "3"), OrderItem.of(new BigDecimal("26.50"), "4")),
                List.of(OrderItem.of(new BigDecimal("30.25"), "ALL")),
                new BigDecimal("11783.18"), new BigDecimal("-12.5"), new BigDecimal("27.202"), 128);

        assertThat(TelegramMessages.tradingRecord(recordWith(order))).isEqualTo("""
                ✅ Fanding 매매표 판독 완료

                📅 2024-01-15

                📈 매수:
                  1. $27.10 × 3
                  2. $26.50 × 4

                📉 매도:
                  1. $30.25 × 전부

                💵 현사이클 시작: $11783.18
                💵 현사이클 실현수익: $-12.5
                📊 평단: $27.202 | 보유: 128개""");
    }

    @Test
    @DisplayName("수량 ALL은 '전부'로 변환된다")
    void tradingRecord_qty_ALL_becomes_전부() {
        ParsedOrder order = new ParsedOrder(
                List.of(),
                List.of(OrderItem.of(new BigDecimal("80000"), "ALL")),
                null, null, null, 0
        );
        String msg = TelegramMessages.tradingRecord(recordWith(order));

        assertThat(msg).contains("  1. $80000 × 전부");
    }

    @Test
    @DisplayName("매수·매도 주문이 없으면 '없음'이 표시된다")
    void tradingRecord_empty_orders_show_없음() {
        ParsedOrder order = new ParsedOrder(List.of(), List.of(), null, null, null, 0);
        String msg = TelegramMessages.tradingRecord(recordWith(order));

        assertThat(msg).contains("📈 매수:\n  없음");
        assertThat(msg).contains("📉 매도:\n  없음");
    }

    @Test
    @DisplayName("현사이클시작·평단이 null이면 '-'로 표시된다")
    void tradingRecord_null_summary_shows_dash() {
        ParsedOrder order = new ParsedOrder(List.of(), List.of(), null, null, null, 0);
        String msg = TelegramMessages.tradingRecord(recordWith(order));

        assertThat(msg).contains("💵 현사이클 시작: $-");
        assertThat(msg).contains("📊 평단: $- |");
    }

    @Test
    @DisplayName("price가 null인 OrderItem은 메시지에서 제외된다")
    void tradingRecord_null_price_items_filtered() {
        ParsedOrder order = new ParsedOrder(
                List.of(OrderItem.of(null, null), OrderItem.of(new BigDecimal("75000"), "100")),
                List.of(),
                null, null, null, 0
        );
        String msg = TelegramMessages.tradingRecord(recordWith(order));

        assertThat(msg).contains("  1. $75000 × 100");
        assertThat(msg).doesNotContain("  2.");
    }
}
