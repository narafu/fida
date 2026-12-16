package com.fida.domain.model;

import java.math.BigDecimal;

public record OrderItem(
        BigDecimal price, // null 허용
        String qty // null 허용
) {
    public static final String ALL = "ALL"; // 전량 주문 표기

    public boolean isAll() {
        return ALL.equals(qty);
    }

    // KISTA로 보낼 수 있는 행인지 — 가격이 양수이고 수량이 전량(ALL)이거나 양의 정수
    public boolean isSubmittable() {
        return price != null && price.signum() > 0 && (isAll() || quantity() > 0);
    }

    // 전량이면 null, 비었거나 파싱 불가면 0, 그 외 정수 수량 (전송 전 isSubmittable로 0을 걸러낸다)
    public Integer quantity() {
        if (isAll()) return null;
        if (qty == null || qty.isBlank()) return 0;
        try {
            return Integer.parseInt(qty.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
