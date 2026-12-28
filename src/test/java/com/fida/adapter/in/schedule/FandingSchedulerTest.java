package com.fida.adapter.in.schedule;

import com.fida.application.port.input.ProcessTradingRecordUseCase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("FandingScheduler 테스트")
class FandingSchedulerTest {

    private final ProcessTradingRecordUseCase useCase = mock(ProcessTradingRecordUseCase.class);
    private final TaskScheduler taskScheduler = mock(TaskScheduler.class);
    // 07:00 KST 기동으로 고정 — 재시도 시각을 정확히 비교한다
    private static final Instant STARTED_AT = Instant.parse("2026-12-15T22:00:00Z");
    private final FandingScheduler scheduler =
            new FandingScheduler(useCase, taskScheduler, Clock.fixed(STARTED_AT, ZoneId.of("Asia/Seoul")));

    @Test
    @DisplayName("정규 실행이 성공하면 재시도를 예약하지 않는다")
    void run_does_not_schedule_retry_on_success() {
        when(useCase.runScheduled()).thenReturn(true);

        scheduler.run();

        verify(useCase).runScheduled();
        verifyNoInteractions(taskScheduler);
    }

    @Test
    @DisplayName("정규 실행이 실패하면 기동 시각에서 20분 뒤로 재시도를 1회 예약한다")
    void run_schedules_retry_after_20_minutes_on_failure() {
        when(useCase.runScheduled()).thenReturn(false);
        scheduler.run();

        var retryAt = ArgumentCaptor.forClass(Instant.class);
        verify(taskScheduler, times(1)).schedule(any(Runnable.class), retryAt.capture());
        assertThat(retryAt.getValue()).isEqualTo(STARTED_AT.plusSeconds(20 * 60));
        verify(useCase, never()).retryScheduled(); // 예약만 하고 바로 돌리지 않는다
    }

    @Test
    @DisplayName("예약된 재시도는 retryScheduled()를 부르고 다시 예약하지 않는다")
    void retry_runs_once_without_rescheduling() {
        when(useCase.runScheduled()).thenReturn(false);
        scheduler.run();
        var retry = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(retry.capture(), any(Instant.class));

        retry.getValue().run();

        verify(useCase, times(1)).runScheduled();
        verify(useCase, times(1)).retryScheduled();
        verify(taskScheduler, times(1)).schedule(any(Runnable.class), any(Instant.class));
    }

    @Test
    @DisplayName("run()은 화~토 07:00 KST cron과 Asia/Seoul 타임존으로 고정되어야 한다")
    void run_has_correct_cron_and_timezone() throws NoSuchMethodException {
        Scheduled annotation = FandingScheduler.class.getDeclaredMethod("run")
                .getAnnotation(Scheduled.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.cron()).isEqualTo("0 0 7 * * TUE-SAT");
        assertThat(annotation.zone()).isEqualTo("Asia/Seoul");
    }

    @Test
    @DisplayName("FandingScheduler는 fida.scheduler.enabled=false이면 비활성화되어야 한다")
    void scheduler_can_be_disabled_by_property() {
        ConditionalOnProperty condition = FandingScheduler.class.getAnnotation(ConditionalOnProperty.class);

        assertThat(condition).isNotNull();
        assertThat(condition.name()).containsExactly("fida.scheduler.enabled");
        assertThat(condition.havingValue()).isEqualTo("true");
        assertThat(condition.matchIfMissing()).isTrue();
    }
}
