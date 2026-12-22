package com.fida.application.port.input;

public interface ProcessTradingRecordUseCase {

    // 스크래핑부터 KISTA 전송까지 전체 실행
    void process();

    // 07:20 재시도 — 같은 날 이미 복구됐으면 건너뛰고, 일부 단계만 실패했으면 그 단계만, 그 외에는 전체를 다시 실행한다
    void retryFailedSteps();
}
