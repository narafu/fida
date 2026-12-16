package com.fida.adapter.out.kista;

import com.fida.domain.model.Order;
import com.fida.domain.model.OrderItem;
import com.fida.domain.model.TradingRecord;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

record FidaOrderRequest(
        LocalDate tradeDate,
        String ticker,
        BigDecimal currentCycleStart,
        BigDecimal currentCycleRealizedPnl,
        BigDecimal avgPrice,
        int holdings,
        List<Order> orders
) {
    public static FidaOrderRequest of(TradingRecord record, String ticker) {
        var parsedOrder = record.order();

        // OCR 파싱 결과가 모순되거나 불완전하면 외부 API까지 보내지 않고 즉시 차단한다.
        parsedOrder.requireSubmittable();

        List<Order> orders = Stream.concat(
                parsedOrder.buyOrders().stream().map(item -> toOrder(item, Order.OrderDirection.BUY)),
                parsedOrder.sellOrders().stream().map(item -> toOrder(item, Order.OrderDirection.SELL))
        ).toList();

        return new FidaOrderRequest(
                record.date(),
                ticker,
                parsedOrder.currentCycleStart(),
                Objects.requireNonNullElse(parsedOrder.currentCycleRealizedPnl(), BigDecimal.ZERO),
                parsedOrder.avgPrice(),
                parsedOrder.holdings(),
                orders
        );
    }

    // requireSubmittable을 통과한 행만 들어온다 — 가격·수량 기본값 대체 없음
    private static Order toOrder(OrderItem item, Order.OrderDirection direction) {
        return new Order(Order.OrderType.LIMIT, direction, item.quantity(), item.price());
    }
}
