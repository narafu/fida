package com.fida.application.port.input;

// 스크래핑부터 KISTA 전송까지의 실행 — 실패 알림과 heartbeat까지 책임진다. 동시에 하나만 돈다
public interface ProcessTradingRecordUseCase {

    // 수동 전체 실행 — 실패하면 알린 뒤 예외를 던지고, 다른 실행이 진행 중이면 알림 없이 RunInProgressException을 던진다
    void runManually();

    // 07:00 정규 전체 실행 — 실패(다른 실행이 진행 중인 경우 포함)를 알리고 false를 돌려준다. 호출자가 재시도를 예약한다
    boolean runScheduled();

    // 07:20 재시도 — 같은 날 이미 복구됐으면 건너뛰고, 일부 단계만 실패했으면 그 단계만, 그 외에는 전체를 다시 실행한다. 다른 실행이 진행 중이면 끝나기를 기다린다. 실패하면 알림만 남긴다
    void retryScheduled();
}
