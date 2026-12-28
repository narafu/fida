package com.fida.application.service;

import com.fida.application.port.input.ProcessTradingRecordUseCase;
import com.fida.application.port.output.HeartbeatPort;
import com.fida.application.port.output.OperationsAlertPort;
import com.fida.domain.exception.RunInProgressException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

// 실행 총괄 — 동시 실행 차단, 실패 알림(유일한 경로), 스케줄 성공 신호. 단계 순서와 재시도 범위는 TradingPipeline이 정한다
@Slf4j
@Service
@RequiredArgsConstructor
public class TradingRunService implements ProcessTradingRecordUseCase {

    private static final Duration NO_WAIT = Duration.ZERO;
    // 재시도가 앞 실행을 기다리는 한도 — 07:20 + 5분 + 예상 최악 소요 약 15분(KISTA 전송까지)이 배포 금지 창(07:45, kista-infra deploy/app-policy) 안에 들도록.
    // 남는 여유는 5분이다. 전송 뒤 알림까지 모두 타임아웃에 가까우면 거의 다 쓴다
    private static final Duration RETRY_WAIT = Duration.ofMinutes(5);

    private final TradingPipeline pipeline;
    private final OperationsAlertPort alerts; // 실패 알림 — 이 클래스가 유일한 발신처
    private final HeartbeatPort heartbeat;

    private final Semaphore slot = new Semaphore(1); // 실행 자리 하나 — 수동·스케줄·재시도가 함께 쓴다

    @Override
    public void runManually() {
        // 실행 표시는 실패 로그·알림 로그까지 붙인 뒤 지운다
        try {
            runExclusively(RunTrigger.MANUAL, NO_WAIT, pipeline::process);
        } catch (RunInProgressException e) {
            // 실패가 아니라 거절 — 호출자가 바로 알 수 있으므로 텔레그램으로 알리지 않는다
            log.warn("{} 거절: {}", RunTrigger.MANUAL.stage(), e.getMessage());
            throw e;
        } catch (RuntimeException | Error e) {
            reportFailure(RunTrigger.MANUAL.stage(), e);
            throw e;
        } finally {
            RunLogContext.clear();
        }
    }

    @Override
    public boolean runScheduled() {
        return runOnSchedule(RunTrigger.SCHEDULED, NO_WAIT, pipeline::process);
    }

    @Override
    public void retryScheduled() {
        // 그날의 마지막 자동 실행이라 거절하지 않고 기다린다 — 앞 실행이 성공했으면 건너뛰고, 실패했으면 이어서 복구한다
        runOnSchedule(RunTrigger.SCHEDULED_RETRY, RETRY_WAIT, pipeline::retryFailedSteps);
    }

    // 스케줄 실행은 돌려줄 호출자가 없다 — 거절도 실패로 알려야 그날 실행이 빠진 것을 알 수 있다
    private boolean runOnSchedule(RunTrigger trigger, Duration maxWait, Runnable action) {
        // 실행 표시는 실패 로그·알림 로그·heartbeat까지 붙인 뒤 지운다
        try {
            try {
                runExclusively(trigger, maxWait, action);
            } catch (Exception | Error e) {
                // Error도 실패로 다룬다 — 놓치면 알림도 07:20 재시도도 없이 그날 주문이 빠진다
                reportFailure(trigger.stage(), e);
                return false;
            }
            heartbeat.ping(); // 스케줄 실행 성공 신호 — dead-man's switch, 핑 실패가 재시도를 유발하지 않도록 실행 try 밖
            return true;
        } finally {
            RunLogContext.clear();
        }
    }

    // 한 번에 하나만 돌린다 — 앞 실행이 maxWait 안에 끝나지 않으면 거절한다
    private void runExclusively(RunTrigger trigger, Duration maxWait, Runnable action) {
        if (!acquireSlot(maxWait)) {
            throw new RunInProgressException();
        }
        try {
            RunLogContext.start(trigger); // 자리를 잡은 실행에만 붙인다
            action.run();
        } finally {
            slot.release();
        }
    }

    private boolean acquireSlot(Duration maxWait) {
        try {
            return slot.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void reportFailure(String stage, Throwable cause) {
        log.error("{} 실패", stage, cause);
        try {
            alerts.notifyApplicationFailure(stage, cause);
        } catch (RuntimeException | Error e) {
            // 알림이 실패해도 07:20 재시도 예약과 원래 예외 전파는 이어져야 한다
            log.error("{} 실패 알림 전송 실패", stage, e);
        }
    }
}
