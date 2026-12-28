package com.fida.application.service;

import org.slf4j.MDC;

import java.util.UUID;

// 실행 하나의 로그 줄에 붙는 표시 — [run=<id 8자리> <경로>] (logging.pattern.correlation)
// 스케줄 스레드는 다시 쓰이므로 실행이 끝나면 반드시 지운다
final class RunLogContext {

    static final String RUN_ID = "runId"; // MDC 키 — logging.pattern.correlation의 %X{runId}와 같은 이름
    static final String TRIGGER = "trigger"; // MDC 키 — logging.pattern.correlation의 %X{trigger}와 같은 이름

    private RunLogContext() {}

    // 실행 자리를 잡은 뒤에만 부른다 — 거절된 실행에는 표시를 남기지 않는다
    static void start(RunTrigger trigger) {
        MDC.put(RUN_ID, UUID.randomUUID().toString().substring(0, 8));
        MDC.put(TRIGGER, trigger.name());
    }

    static void clear() {
        MDC.remove(RUN_ID);
        MDC.remove(TRIGGER);
    }
}
