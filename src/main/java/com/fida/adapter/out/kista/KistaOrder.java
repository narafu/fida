package com.fida.adapter.out.kista;

import java.math.BigDecimal;

// KISTA 전송 JSON의 orders[] 한 줄 — 외부 계약 모양이라 도메인이 아닌 kista 어댑터에 둔다.
// 필드명·enum 값은 kista FidaOrderRequest 계약과 같아야 한다(이름 바꾸지 말 것)
record KistaOrder(
        OrderType orderType,
        OrderDirection direction,
        Integer quantity,
        BigDecimal price
) {
    enum OrderType {
        LOC,   // Limit On Close: 종가 지정가 주문
        MOC,   // Market On Close: 종가 시장가 주문
        LIMIT  // 일반 지정가 주문 (fida는 이것만 보낸다)
    }

    enum OrderDirection {BUY, SELL}
}
