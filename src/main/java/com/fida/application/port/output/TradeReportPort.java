package com.fida.application.port.output;

import com.fida.domain.model.TradingRecord;

import java.util.UUID;

// 매매 결과 보고 — 그날 무엇을 읽고 KISTA에 어떻게 반영했는지 사람에게 알린다
public interface TradeReportPort {
    // 매매 알림 — 재시도 대상 단계라 실패 시 NotifyException 전파 (호출측이 실패를 집계)
    void notify(TradingRecord record);

    // 이하 KISTA 결과 알림은 best-effort — 실패해도 예외를 던지지 않음
    void notifyKistaSuccess(TradingRecord record, UUID savedId);

    // KISTA 409 경고 — 처음 보낸 값이 KISTA에 남아 있어 이번 매매 알림 값과 다를 수 있음을 알림 (실패 아님)
    void notifyKistaAlreadyStored(TradingRecord record);
}
