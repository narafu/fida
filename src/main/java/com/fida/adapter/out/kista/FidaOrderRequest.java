package com.fida.adapter.out.kista;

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
        List<KistaOrder> orders
) {
    public static FidaOrderRequest of(TradingRecord record, String ticker) {
        var parsedOrder = record.order();

        List<KistaOrder> orders = Stream.concat(
                parsedOrder.buyOrders().stream().map(item -> toOrder(item, KistaOrder.OrderDirection.BUY)),
                parsedOrder.sellOrders().stream().map(item -> toOrder(item, KistaOrder.OrderDirection.SELL))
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

    // 검증(TradingRecordService가 OCR 직후 호출하는 requireSubmittable)을 통과한 행만 들어온다 — 가격·수량 기본값 대체 없음
    private static KistaOrder toOrder(OrderItem item, KistaOrder.OrderDirection direction) {
        return new KistaOrder(KistaOrder.OrderType.LIMIT, direction, item.quantity(), item.price());
    }
}
