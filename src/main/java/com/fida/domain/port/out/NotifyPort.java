package com.fida.domain.port.out;

import com.fida.domain.model.TradingRecord;

import java.util.UUID;

public interface NotifyPort {
    // 매매 알림 — 실패 시 NotifyException 전파 (호출측이 실패를 집계)
    void notify(TradingRecord record);

    // 이하 부가 알림은 best-effort — 실패해도 예외를 던지지 않음
    void notifyKistaSuccess(TradingRecord record, UUID savedId);

    // KISTA 409 경고 — 처음 보낸 값이 KISTA에 남아 있어 시트와 다를 수 있음을 알림 (실패 아님)
    void notifyKistaAlreadyStored(TradingRecord record);

    // Gemini API 오류 알림 (재시도 소진 또는 비-503 오류)
    void notifyGeminiError(Exception cause);

    // 실행 실패 알림 — 실패 알림의 단일 경로. 호출 최상위(스케줄러·HTTP 예외 핸들러)만 호출하고, suppressed 실패도 함께 알린다
    void notifyApplicationFailure(String stage, Exception cause);

    // OCR 파싱 결과 의심 시 경고 알림 (전송은 차단하지 않음)
    void notifyOcrWarning(String warning);
}
