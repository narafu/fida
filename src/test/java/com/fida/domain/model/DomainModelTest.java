package com.fida.domain.model;

import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.exception.StalePostException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("도메인 모델 테스트")
class DomainModelTest {

    @Test
    @DisplayName("ScrapedPost는 게시글 메타와 매매표 이미지를 담는다")
    void scrapedPost_holds_post_meta_and_image() {
        byte[] img = {1, 2, 3};
        var post = new ScrapedPost("제목", LocalDate.of(2024, 1, 15), "https://example.com", img);

        assertThat(post.postTitle()).isEqualTo("제목");
        assertThat(post.postDate()).isEqualTo(LocalDate.of(2024, 1, 15));
        assertThat(post.postUrl()).isEqualTo("https://example.com");
        assertThat(post.image()).isEqualTo(img);
    }

    @Test
    @DisplayName("OrderItem은 price와 qty가 null일 수 있다")
    void orderItem_allows_null_price_and_qty() {
        var withValues = OrderItem.of(new BigDecimal("75000"), "100");
        var withNulls = OrderItem.of(null, null);
        var withAll = OrderItem.of(new BigDecimal("80000"), "ALL");

        assertThat(withValues.price()).isEqualByComparingTo(new BigDecimal("75000"));
        assertThat(withValues.quantity()).isEqualTo(new OrderQuantity.Shares(100));
        assertThat(withNulls.price()).isNull();
        assertThat(withNulls.quantity()).isEqualTo(new OrderQuantity.Invalid(null));
        assertThat(withAll.quantity()).isEqualTo(new OrderQuantity.All());
    }

    @Test
    @DisplayName("ParsedOrder는 매수/매도 목록과 현사이클 시작 정보를 담는다")
    void parsedOrder_holds_buy_sell_and_balance() {
        var buy = OrderItem.of(new BigDecimal("75000"), "100");
        var sell = OrderItem.of(new BigDecimal("80000"), "ALL");
        var order = new ParsedOrder(
                List.of(buy), List.of(sell),
                new BigDecimal("1000000"), null, new BigDecimal("72000"), 200
        );

        assertThat(order.buyOrders()).hasSize(1);
        assertThat(order.sellOrders()).hasSize(1);
        assertThat(order.currentCycleStart()).isEqualByComparingTo(new BigDecimal("1000000"));
        assertThat(order.avgPrice()).isEqualByComparingTo(new BigDecimal("72000"));
        assertThat(order.holdings()).isEqualTo(200);
    }

    @Test
    @DisplayName("ParsedOrder holdings가 0이면 avgPrice는 null이어야 한다")
    void parsedOrder_avgPrice_is_null_when_holdings_zero() {
        var order = new ParsedOrder(List.of(), List.of(), null, null, null, 0);

        assertThat(order.holdings()).isZero();
        assertThat(order.avgPrice()).isNull();
    }

    @Test
    @DisplayName("TradingRecord.of()는 ScrapedPost와 ParsedOrder로부터 생성된다")
    void tradingRecord_created_from_post_and_order() {
        var post = new ScrapedPost("매매표", LocalDate.of(2024, 1, 15), "https://fanding.kr/1", new byte[0]);
        var parsedOrder = new ParsedOrder(List.of(), List.of(), null, null, null, 0);

        var record = TradingRecord.of(post, parsedOrder);

        assertThat(record.date()).isEqualTo(LocalDate.of(2024, 1, 15));
        assertThat(record.order()).isEqualTo(parsedOrder);
    }

    @Test
    @DisplayName("OrderQuantity.parse는 ALL이면 전량, 양의 정수면 주식 수, 그 외는 쓸 수 없는 값(빈 값은 원문 null)")
    void orderQuantity_parse_rules() {
        assertThat(OrderQuantity.parse("ALL")).isEqualTo(new OrderQuantity.All());
        assertThat(OrderQuantity.parse(" 12 ")).isEqualTo(new OrderQuantity.Shares(12));
        assertThat(OrderQuantity.parse(null)).isEqualTo(new OrderQuantity.Invalid(null));
        assertThat(OrderQuantity.parse(" ")).isEqualTo(new OrderQuantity.Invalid(null));
        assertThat(OrderQuantity.parse("abc")).isEqualTo(new OrderQuantity.Invalid("abc"));
        assertThat(OrderQuantity.parse("0")).isEqualTo(new OrderQuantity.Invalid("0"));
        assertThat(OrderQuantity.parse("-3")).isEqualTo(new OrderQuantity.Invalid("-3"));
        assertThat(OrderItem.of(null, "ALL").isAll()).isTrue();
        assertThat(OrderItem.of(null, "10").isAll()).isFalse();
    }

    @Test
    @DisplayName("OrderQuantity는 전량·주식 수만 전송 가능하고, 표기는 원문을 유지한다")
    void orderQuantity_submittable_and_text() {
        assertThat(new OrderQuantity.All().isSubmittable()).isTrue();
        assertThat(new OrderQuantity.Shares(3).isSubmittable()).isTrue();
        assertThat(new OrderQuantity.Invalid(null).isSubmittable()).isFalse();
        assertThat(new OrderQuantity.Invalid("abc").isSubmittable()).isFalse();

        assertThat(new OrderQuantity.All().text()).isEqualTo("ALL");
        assertThat(new OrderQuantity.Shares(3).text()).isEqualTo("3");
        assertThat(new OrderQuantity.Invalid(null).text()).isNull();
        assertThat(new OrderQuantity.Invalid("abc").text()).isEqualTo("abc");
        assertThat(OrderItem.of(null, "5")).hasToString("OrderItem[price=null, qty=5]");
    }

    @Test
    @DisplayName("Shares는 0 이하 주식 수를 받지 않는다")
    void shares_rejects_non_positive_count() {
        assertThatThrownBy(() -> new OrderQuantity.Shares(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("OrderItem.isSubmittable은 양수 가격과 양의 정수 수량(또는 ALL)일 때만 true")
    void orderItem_isSubmittable_rules() {
        var price = new BigDecimal("26.10");
        assertThat(OrderItem.of(price, "32").isSubmittable()).isTrue();
        assertThat(OrderItem.of(price, "ALL").isSubmittable()).isTrue();
        assertThat(OrderItem.of(price, null).isSubmittable()).isFalse();
        assertThat(OrderItem.of(price, "abc").isSubmittable()).isFalse();
        assertThat(OrderItem.of(price, "0").isSubmittable()).isFalse();
        assertThat(OrderItem.of(null, "32").isSubmittable()).isFalse();
        assertThat(OrderItem.of(BigDecimal.ZERO, "32").isSubmittable()).isFalse();
    }

    @Test
    @DisplayName("ParsedOrder.requireSubmittable은 가격·수량을 못 읽은 주문 행이 있으면 차단")
    void parsedOrder_requireSubmittable_blocks_incomplete_rows() {
        var ok = OrderItem.of(new BigDecimal("26.10"), "32");
        var noQty = OrderItem.of(new BigDecimal("26.30"), null);
        var noPrice = OrderItem.of(null, "ALL");
        assertThatThrownBy(() -> new ParsedOrder(List.of(ok, noQty), List.of(), BigDecimal.TEN, BigDecimal.ZERO, null, 0).requireSubmittable())
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("가격·수량");
        assertThatThrownBy(() -> new ParsedOrder(List.of(ok), List.of(noPrice), BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, 5).requireSubmittable())
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("가격·수량");
        new ParsedOrder(List.of(ok), List.of(OrderItem.of(new BigDecimal("26.64"), "ALL")), BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, 5).requireSubmittable();
    }

    @Test
    @DisplayName("ParsedOrder.requireSubmittable은 currentCycleStart 누락·0 이하, holdings=0에 SELL이면 차단")
    void parsedOrder_requireSubmittable() {
        var sell = List.of(OrderItem.of(new BigDecimal("1"), "1"));
        assertThatThrownBy(() -> new ParsedOrder(List.of(), List.of(), null, null, null, 1).requireSubmittable())
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("currentCycleStart");
        assertThatThrownBy(() -> new ParsedOrder(List.of(), List.of(), BigDecimal.ZERO, null, null, 1).requireSubmittable())
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("currentCycleStart");
        assertThatThrownBy(() -> new ParsedOrder(List.of(), sell, BigDecimal.TEN, null, null, 0).requireSubmittable())
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("holdings=0");
        new ParsedOrder(List.of(), sell, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, 1).requireSubmittable();
    }

    @Test
    @DisplayName("ParsedOrder.requireSubmittable은 보유가 있는데 평단이 없거나 0 이하면 차단")
    void parsedOrder_requireSubmittable_blocks_holdings_without_avgPrice() {
        for (var avgPrice : Arrays.asList(null, BigDecimal.ZERO, new BigDecimal("-1"))) {
            assertThatThrownBy(() -> new ParsedOrder(List.of(), List.of(), BigDecimal.TEN, BigDecimal.ZERO, avgPrice, 1).requireSubmittable())
                    .isInstanceOf(OcrValidationException.class).hasMessageContaining("평단");
        }
        // 보유가 0이면 평단이 없는 것이 정상
        new ParsedOrder(List.of(), List.of(), BigDecimal.TEN, BigDecimal.ZERO, null, 0).requireSubmittable();
    }

    @Test
    @DisplayName("ParsedOrder.requireSubmittable은 현사이클 실현손익이 없으면 차단하고 0·음수는 통과")
    void parsedOrder_requireSubmittable_blocks_missing_realizedPnl() {
        assertThatThrownBy(() -> new ParsedOrder(List.of(), List.of(), BigDecimal.TEN, null, null, 0).requireSubmittable())
                .isInstanceOf(OcrValidationException.class).hasMessageContaining("실현손익");
        for (var pnl : List.of(BigDecimal.ZERO, new BigDecimal("-4457.80"))) {
            new ParsedOrder(List.of(), List.of(), BigDecimal.TEN, pnl, null, 0).requireSubmittable();
        }
    }

    @Test
    @DisplayName("ScrapedPost.requireNotOlderThan은 실행일보다 이른 글만 StalePostException으로 차단")
    void scrapedPost_requireNotOlderThan_rejects_only_older_posts() {
        var post = new ScrapedPost("Privacy 1/15", LocalDate.of(2024, 1, 15), "https://fanding.kr/1", new byte[]{1});

        assertThatThrownBy(() -> post.requireNotOlderThan(LocalDate.of(2024, 1, 16)))
                .isInstanceOf(StalePostException.class)
                .hasMessageContaining("2024-01-15")
                .hasMessageContaining("https://fanding.kr/1");
        post.requireNotOlderThan(LocalDate.of(2024, 1, 15));
        post.requireNotOlderThan(LocalDate.of(2024, 1, 13));
    }

    @Test
    @DisplayName("ParsedOrder.hasSellWithoutHoldings는 보유가 0인데 매도 주문이 있을 때만 참이다")
    void parsedOrder_hasSellWithoutHoldings() {
        var sell = List.of(OrderItem.of(BigDecimal.TEN, "1"));
        assertThat(new ParsedOrder(List.of(), sell, BigDecimal.TEN, null, null, 0).hasSellWithoutHoldings()).isTrue();
        assertThat(new ParsedOrder(List.of(), sell, BigDecimal.TEN, null, null, 1).hasSellWithoutHoldings()).isFalse();
        assertThat(new ParsedOrder(List.of(), List.of(), BigDecimal.TEN, null, null, 0).hasSellWithoutHoldings()).isFalse();
    }

    @Test
    @DisplayName("다시 읽은 판독은 앞에서 읽은 값이 사라지거나 달라지면 어긋나고, 못 읽은 값이 채워지면 어긋나지 않는다")
    void reread_contradicts_only_when_read_values_are_lost_or_changed() {
        var buy = OrderItem.of(new BigDecimal("30.5"), "10");
        var full = reading(List.of(buy), "5000", "0", "31.2", 40);

        // 자릿수 표기만 다르거나 못 읽은 값이 채워진 경우
        assertThat(full.contradicts(reading(List.of(buy), "5000.00", "0.00", "31.20", 40))).isFalse();
        assertThat(full.contradicts(reading(List.of(), null, null, null, 0))).isFalse();
        assertThat(full.contradicts(reading(List.of(OrderItem.of(new BigDecimal("30.5"), null)), "0", null, "0", 40))).isFalse();

        // 앞에서 통째로 못 읽은 행이 위에 채워져 순번이 밀린 경우
        var filled = OrderItem.of(new BigDecimal("29.1"), "3");
        assertThat(reading(List.of(filled, buy), "5000", "0", "31.2", 40).contradicts(full)).isFalse();

        // 금액·보유·주문 행이 하나씩 달라지거나 사라진 경우
        assertThat(reading(List.of(buy), "5001", "0", "31.2", 40).contradicts(full)).isTrue();
        assertThat(reading(List.of(buy), "5000", "1", "31.2", 40).contradicts(full)).isTrue();
        assertThat(reading(List.of(buy), "5000", "0", null, 40).contradicts(full)).isTrue();
        assertThat(reading(List.of(buy), "5000", "0", "31.2", 0).contradicts(full)).isTrue();
        assertThat(reading(List.of(), "5000", "0", "31.2", 40).contradicts(full)).isTrue();
        assertThat(reading(List.of(OrderItem.of(new BigDecimal("30.5"), "ALL")), "5000", "0", "31.2", 40).contradicts(full)).isTrue();
    }

    private static ParsedOrder reading(List<OrderItem> buyOrders, String start, String pnl, String avgPrice, int holdings) {
        return new ParsedOrder(buyOrders, List.of(), decimal(start), decimal(pnl), decimal(avgPrice), holdings);
    }

    private static BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }
}
