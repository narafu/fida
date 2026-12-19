package com.fida.domain.model;

// 주문 한 줄의 수량 — 전량, 양의 주식 수, 주문에 쓸 수 없는 값 중 하나.
// 문자열을 그대로 들고 다니며 쓰는 곳마다 파싱하던 것을 타입으로 바꿔, 전송 가능 여부와 표기를 한곳에서 정한다
public sealed interface OrderQuantity {

    String ALL_NOTATION = "ALL"; // OCR 프롬프트가 "남은전부"/"전부"를 이 값으로 받는다

    // 전량 주문
    record All() implements OrderQuantity {
    }

    // 양의 정수 주식 수
    record Shares(int count) implements OrderQuantity {
        public Shares {
            if (count <= 0) throw new IllegalArgumentException("주식 수는 양수여야 합니다: " + count);
        }
    }

    // 주문 수량으로 쓸 수 없는 값 — 빈 칸이면 raw가 null, 숫자가 아니거나 0 이하면 원문을 시트·알림 표기용으로 보존
    record Invalid(String raw) implements OrderQuantity {
    }

    // OCR 원문 → 수량. 정수 판독은 기존 규칙(Integer.parseInt, 앞뒤 공백 무시) 그대로다
    static OrderQuantity parse(String raw) {
        if (raw == null || raw.isBlank()) return new Invalid(null);
        if (ALL_NOTATION.equals(raw)) return new All();
        try {
            int count = Integer.parseInt(raw.trim());
            return count > 0 ? new Shares(count) : new Invalid(raw);
        } catch (NumberFormatException e) {
            return new Invalid(raw);
        }
    }

    // KISTA로 보낼 수 있는 수량인지
    default boolean isSubmittable() {
        return this instanceof All || this instanceof Shares;
    }

    // 시트·로그 표기 원문 — 빈 칸이면 null
    default String text() {
        return switch (this) {
            case All() -> ALL_NOTATION;
            case Shares(var count) -> String.valueOf(count);
            case Invalid(var raw) -> raw;
        };
    }
}
