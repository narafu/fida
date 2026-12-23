package com.fida.domain.model;

import com.fida.domain.exception.OcrValidationException;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;

public record ParsedOrder(
        List<OrderItem> buyOrders,
        List<OrderItem> sellOrders,
        BigDecimal currentCycleStart, // null 허용
        BigDecimal currentCycleRealizedPnl, // null 허용
        BigDecimal avgPrice, // null 허용
        int holdings
) {
    // 알림 사유 앞부분 — 텔레그램이 180자에서 자르므로 원인과 조치를 맨 앞에 둔다
    private static final String VALIDATION_FAILED = "OCR 결과 검증 실패(알림·KISTA 전송 보류): ";

    // 보유가 0인데 매도 주문이 있는 모순 — 보유 수량을 읽지 못한 OCR 결과에서 나타난다
    public boolean hasSellWithoutHoldings() {
        return holdings == 0 && !sellOrders.isEmpty();
    }

    // OCR 파싱 결과가 모순·불완전하면 알림·KISTA 어디에도 반영하기 전에 차단 — 실패는 실행 실패로 전파돼 07:20 재시도에서 OCR을 다시 탄다
    public void requireSubmittable() {
        if (hasSellWithoutHoldings()) {
            throw new OcrValidationException(VALIDATION_FAILED + "holdings=0인데 SELL 주문이 있습니다");
        }
        if (currentCycleStart == null || currentCycleStart.compareTo(BigDecimal.ZERO) <= 0) {
            throw new OcrValidationException(VALIDATION_FAILED + "currentCycleStart가 없거나 0 이하입니다 (value=" + currentCycleStart + ")");
        }
        // 가격·수량을 못 읽은 행이 0원·0주 주문으로 나가지 않도록 차단
        var incomplete = Stream.concat(buyOrders.stream(), sellOrders.stream())
                .filter(item -> !item.isSubmittable())
                .toList();
        if (!incomplete.isEmpty()) {
            throw new OcrValidationException(VALIDATION_FAILED + "가격·수량을 읽지 못한 주문 행 " + incomplete);
        }
        // 보유가 있는데 평단이 없으면 KISTA가 그날 주문을 계산하지 못한다
        if (holdings > 0 && (avgPrice == null || avgPrice.signum() <= 0)) {
            throw new OcrValidationException(VALIDATION_FAILED + "보유 " + holdings + "주인데 평단이 없거나 0 이하입니다 (value=" + avgPrice + ")");
        }
        // null을 0으로 대신하면 KISTA 배수(주문 수량)가 틀어진다. 0·음수는 정상 값
        if (currentCycleRealizedPnl == null) {
            throw new OcrValidationException(VALIDATION_FAILED + "현사이클 실현손익을 읽지 못했습니다");
        }
    }
}
