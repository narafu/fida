package com.fida.application.service;

// 실행 경로 — 로그의 실행 표시와 실패 알림의 단계 이름을 함께 정한다
enum RunTrigger {
    MANUAL("수동 실행"),
    SCHEDULED("FIDA scheduler"),
    SCHEDULED_RETRY("FIDA scheduler 재시도");

    private final String stage; // 실패 알림에 보이는 단계 이름 — 운영 알림 문구라 바꾸지 않는다

    RunTrigger(String stage) {
        this.stage = stage;
    }

    String stage() {
        return stage;
    }
}
