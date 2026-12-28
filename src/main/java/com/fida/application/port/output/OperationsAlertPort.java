package com.fida.application.port.output;

import java.util.List;

// 운영 알림 — 실행 실패와 판독 의심처럼 사람이 확인해야 할 일. 모두 best-effort라 예외를 던지지 않는다
public interface OperationsAlertPort {
    // 실행 실패 알림 — 실패 알림의 단일 경로. TradingRunService만 호출하고, suppressed 실패도 함께 알린다
    void notifyApplicationFailure(String stage, Throwable cause);

    // OCR 판독 의심 경고 — 한 번의 판독에서 나온 경고를 한 알림으로 묶는다 (전송은 차단하지 않음)
    void notifyOcrWarnings(List<String> warnings);
}
