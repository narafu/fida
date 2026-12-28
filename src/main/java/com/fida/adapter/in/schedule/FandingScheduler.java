package com.fida.adapter.in.schedule;

import com.fida.application.port.input.ProcessTradingRecordUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

// 실행 시각과 재시도 예약만 맡는다 — 실패 알림·heartbeat는 유스케이스가 처리한다
@Component
@ConditionalOnProperty(name = "fida.scheduler.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class FandingScheduler {

    // 07:00 실패 시 1회 재시도 지연 — 07:20 기동, 배포 가드(06:55~07:45 KST) 안에서 끝나도록 맞춤
    static final Duration RETRY_DELAY = Duration.ofMinutes(20);

    private final ProcessTradingRecordUseCase useCase;
    private final TaskScheduler taskScheduler;
    private final Clock clock; // 재시도 예약 시각 기준 — ClockConfig

    @Scheduled(cron = "0 0 7 * * TUE-SAT", zone = "Asia/Seoul")
    public void run() {
        var startedAt = clock.instant(); // 재시도 시각을 실패 시점이 아닌 기동 시점 기준으로 고정
        if (!useCase.runScheduled()) {
            // 재시도는 1회 — 재시도까지 실패하면 알림만 남는다
            taskScheduler.schedule(useCase::retryScheduled, startedAt.plus(RETRY_DELAY));
        }
    }
}
