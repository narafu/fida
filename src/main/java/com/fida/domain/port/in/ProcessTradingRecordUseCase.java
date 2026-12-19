package com.fida.domain.port.in;

public interface ProcessTradingRecordUseCase {

    // 스크래핑부터 KISTA 전송까지 전체 실행
    void process();

    // 07:20 재시도 — 같은 날 실패한 단계만 다시 실행한다. 다시 돌릴 상태가 없는 구현은 전체 실행과 같다
    default void retryFailedSteps() {
        process();
    }
}
