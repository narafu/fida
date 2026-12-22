package com.fida.application.service;

import com.fida.application.port.input.ProcessTradingRecordUseCase;
import com.fida.application.port.output.HeartbeatPort;
import com.fida.application.port.output.NotifyPort;
import com.fida.domain.exception.RunInProgressException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicBoolean;

// 실행 총괄 — 동시 실행 차단, 실패 알림(유일한 경로), 스케줄 성공 신호. 단계 순서와 재시도 범위는 TradingPipeline이 정한다
@Slf4j
@Service
@RequiredArgsConstructor
public class TradingRunService implements ProcessTradingRecordUseCase {

    // 실패 알림에 보이는 단계 이름
    private static final String MANUAL = "수동 실행";
    private static final String SCHEDULED = "FIDA scheduler";
    private static final String SCHEDULED_RETRY = "FIDA scheduler 재시도";

    private final TradingPipeline pipeline;
    private final NotifyPort notify;
    private final HeartbeatPort heartbeat;

    private final AtomicBoolean running = new AtomicBoolean(); // 실행 중 여부 — 수동·스케줄·재시도가 함께 쓴다

    @Override
    public void runManually() {
        try {
            runExclusively(pipeline::process);
        } catch (RunInProgressException e) {
            // 실패가 아니라 거절 — 호출자가 바로 알 수 있으므로 텔레그램으로 알리지 않는다
            log.warn("{} 거절: {}", MANUAL, e.getMessage());
            throw e;
        } catch (RuntimeException | Error e) {
            reportFailure(MANUAL, e);
            throw e;
        }
    }

    @Override
    public boolean runScheduled() {
        return runOnSchedule(SCHEDULED, pipeline::process);
    }

    @Override
    public void retryScheduled() {
        runOnSchedule(SCHEDULED_RETRY, pipeline::retryFailedSteps);
    }

    // 스케줄 실행은 돌려줄 호출자가 없다 — 거절도 실패로 알려야 그날 실행이 빠진 것을 알 수 있다
    private boolean runOnSchedule(String stage, Runnable action) {
        try {
            runExclusively(action);
        } catch (Exception e) {
            reportFailure(stage, e);
            return false;
        }
        heartbeat.ping(); // 스케줄 실행 성공 신호 — dead-man's switch, 핑 실패가 재시도를 유발하지 않도록 try 밖
        return true;
    }

    // 먼저 시작한 실행이 끝날 때까지 다른 실행은 기다리지 않고 거절한다
    private void runExclusively(Runnable action) {
        if (!running.compareAndSet(false, true)) {
            throw new RunInProgressException();
        }
        try {
            action.run();
        } finally {
            running.set(false);
        }
    }

    private void reportFailure(String stage, Throwable cause) {
        log.error("{} 실행 실패", stage, cause);
        notify.notifyApplicationFailure(stage, cause);
    }
}
