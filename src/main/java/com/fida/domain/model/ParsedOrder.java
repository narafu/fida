package com.fida.domain.model;

import com.fida.domain.exception.OcrValidationException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public record ParsedOrder(
        List<OrderItem> buyOrders,
        List<OrderItem> sellOrders,
        BigDecimal currentCycleStart, // null 허용
        BigDecimal currentCycleRealizedPnl, // null 허용
        BigDecimal avgPrice, // null 허용
        int holdings
) {

    // 보유가 0인데 매도 주문이 있는 모순 — 보유 수량을 읽지 못한 OCR 결과에서 나타난다
    public boolean hasSellWithoutHoldings() {
        return holdings == 0 && !sellOrders.isEmpty();
    }

    // OCR 파싱 결과가 모순·불완전하면 알림·KISTA 어디에도 반영하기 전에 차단 — 실패는 실행 실패로 전파돼 07:20 재시도에서 OCR을 다시 탄다
    public void requireSubmittable() {
        findDefect().ifPresent(defect -> {
            throw new OcrValidationException(defect);
        });
    }

    public boolean isSubmittable() {
        return findDefect().isEmpty();
    }

    // 보낼 수 없는 사유 — 보낼 수 있으면 빈 값. 재요청(OCR 어댑터)과 차단(requireSubmittable)이 이 판정 하나를 함께 쓴다
    public Optional<String> findDefect() {
        if (hasSellWithoutHoldings()) {
            return Optional.of("holdings=0인데 SELL 주문이 있습니다");
        }
        if (currentCycleStart == null || currentCycleStart.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.of("currentCycleStart가 없거나 0 이하입니다 (value=" + currentCycleStart + ")");
        }
        // 가격·수량을 못 읽은 행이 0원·0주 주문으로 나가지 않도록 차단
        var incomplete = Stream.concat(buyOrders.stream(), sellOrders.stream())
                .filter(item -> !item.isSubmittable())
                .toList();
        if (!incomplete.isEmpty()) {
            return Optional.of("가격·수량을 읽지 못한 주문 행 " + incomplete);
        }
        // 보유가 있는데 평단이 없으면 KISTA가 그날 주문을 계산하지 못한다
        if (holdings > 0 && (avgPrice == null || avgPrice.signum() <= 0)) {
            return Optional.of("보유 " + holdings + "주인데 평단이 없거나 0 이하입니다 (value=" + avgPrice + ")");
        }
        // null을 0으로 대신하면 KISTA 배수(주문 수량)가 틀어진다. 0·음수는 정상 값
        if (currentCycleRealizedPnl == null) {
            return Optional.of("현사이클 실현손익을 읽지 못했습니다");
        }
        return Optional.empty();
    }

    // 같은 표를 먼저 읽은 결과와 어긋나는지 — 앞에서 읽은 값이 사라지거나 달라졌으면 어느 쪽이 맞는지 알 수 없다
    // 앞에서 못 읽은 값(null, 0 이하인 금액·보유, 쓸 수 없는 수량)이 채워지는 것은 어긋난 것이 아니다
    public boolean contradicts(ParsedOrder earlier) {
        return isLostOrChanged(earlier.currentCycleRealizedPnl, currentCycleRealizedPnl)
                || isPositiveLostOrChanged(earlier.currentCycleStart, currentCycleStart)
                || isPositiveLostOrChanged(earlier.avgPrice, avgPrice)
                || (earlier.holdings > 0 && earlier.holdings != holdings)
                || hasLostOrChangedRow(earlier.buyOrders, buyOrders)
                || hasLostOrChangedRow(earlier.sellOrders, sellOrders);
    }

    private static boolean hasLostOrChangedRow(List<OrderItem> earlier, List<OrderItem> current) {
        // 앞에서 통째로 못 읽은 행이 사이에 채워질 수 있어 순번이 아니라 순서로 맞춘다
        int matched = 0;
        for (var row : current) {
            if (matched < earlier.size() && keepsRow(earlier.get(matched), row)) {
                matched++;
            }
        }
        return matched < earlier.size();
    }

    private static boolean keepsRow(OrderItem before, OrderItem after) {
        return !isPositiveLostOrChanged(before.price(), after.price())
                && (!before.quantity().isSubmittable() || before.quantity().equals(after.quantity()));
    }

    private static boolean isPositiveLostOrChanged(BigDecimal before, BigDecimal after) {
        return before != null && before.signum() > 0 && isLostOrChanged(before, after);
    }

    // 표기 자릿수(5000과 5000.00)는 차이로 보지 않는다
    private static boolean isLostOrChanged(BigDecimal before, BigDecimal after) {
        return before != null && (after == null || before.compareTo(after) != 0);
    }
}
