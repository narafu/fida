package com.fida.domain.model;

import java.math.BigDecimal;

public record OrderItem(
        BigDecimal price, // null 허용
        OrderQuantity quantity // null이면 빈 칸(Invalid(null))
) {
    public OrderItem {
        if (quantity == null) quantity = new OrderQuantity.Invalid(null);
    }

    // OCR 원문 수량으로 만든다 — "ALL"은 전량, 양의 정수는 주식 수, 그 외(빈 값 포함)는 쓸 수 없는 값
    public static OrderItem of(BigDecimal price, String rawQuantity) {
        return new OrderItem(price, OrderQuantity.parse(rawQuantity));
    }

    // 시트 빈 줄 채우기용
    public static OrderItem empty() {
        return new OrderItem(null, null);
    }

    public boolean isAll() {
        return quantity instanceof OrderQuantity.All;
    }

    // KISTA로 보낼 수 있는 행인지 — 가격이 양수이고 수량이 전량이거나 양의 정수
    public boolean isSubmittable() {
        return price != null && price.signum() > 0 && quantity.isSubmittable();
    }

    // 검증 실패 메시지·로그에 원문 그대로 보이도록 (예: OrderItem[price=null, qty=5])
    @Override
    public String toString() {
        return "OrderItem[price=" + price + ", qty=" + quantity.text() + "]";
    }
}
