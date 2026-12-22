package com.fida.application.port.output;

import com.fida.domain.model.KistaSendResult;
import com.fida.domain.model.TradingRecord;

public interface KistaPort {
    // 저장 결과 반환(409는 AlreadyStored, 그 외 실패는 KistaException) — ParsedOrder.requireSubmittable 검증을 통과한 기록만 받는다
    KistaSendResult sendOrders(TradingRecord record);
}
