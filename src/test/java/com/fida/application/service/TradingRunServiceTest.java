package com.fida.application.service;

import com.fida.application.port.output.HeartbeatPort;
import com.fida.application.port.output.OperationsAlertPort;
import com.fida.domain.exception.RunInProgressException;
import com.fida.domain.exception.ScraperException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@DisplayName("TradingRunService 테스트")
class TradingRunServiceTest {

    private final TradingPipeline pipeline = mock(TradingPipeline.class);
    private final OperationsAlertPort notify = mock(OperationsAlertPort.class);
    private final HeartbeatPort heartbeat = mock(HeartbeatPort.class);
    private final TradingRunService service = new TradingRunService(pipeline, notify, heartbeat);

    private final ScraperException failure = new ScraperException("스크래핑 실패");

    @Test
    @DisplayName("수동 실행은 전체 파이프라인을 돌리고 알림·heartbeat를 보내지 않는다")
    void manual_success() {
        service.runManually();

        verify(pipeline).process();
        verifyNoInteractions(notify, heartbeat);
    }

    @Test
    @DisplayName("수동 실행이 실패하면 \"수동 실행\"으로 한 번 알리고 예외를 그대로 던진다")
    void manual_failure_notifies_once_and_rethrows() {
        doThrow(failure).when(pipeline).process();

        assertThatThrownBy(service::runManually).isSameAs(failure);

        verify(notify, times(1)).notifyApplicationFailure("수동 실행", failure);
        verifyNoInteractions(heartbeat);
    }

    @Test
    @DisplayName("수동 실행 중 Error가 나도 알린다")
    void manual_error_is_notified() {
        var error = new NoClassDefFoundError("missing");
        doThrow(error).when(pipeline).process();

        assertThatThrownBy(service::runManually).isSameAs(error);

        verify(notify).notifyApplicationFailure("수동 실행", error);
    }

    @Test
    @DisplayName("스케줄 실행이 성공하면 true를 돌려주고 heartbeat를 한 번 보낸다")
    void scheduled_success_pings_heartbeat() {
        assertThat(service.runScheduled()).isTrue();

        InOrder order = inOrder(pipeline, heartbeat);
        order.verify(pipeline).process();
        order.verify(heartbeat).ping();
        verifyNoInteractions(notify);
    }

    @Test
    @DisplayName("스케줄 실행이 실패하면 알리고 false를 돌려주며 heartbeat는 보내지 않는다")
    void scheduled_failure_notifies_without_heartbeat() {
        doThrow(failure).when(pipeline).process();

        assertThat(service.runScheduled()).isFalse();

        verify(notify, times(1)).notifyApplicationFailure("FIDA scheduler", failure);
        verifyNoInteractions(heartbeat);
    }

    @Test
    @DisplayName("스케줄 실행 중 시스템 오류(Error)가 나도 알리고 false를 돌려줘 재시도를 탄다")
    void scheduled_error_is_reported_as_failure() {
        var error = new NoClassDefFoundError("missing");
        doThrow(error).when(pipeline).process();

        assertThat(service.runScheduled()).isFalse();

        verify(notify, times(1)).notifyApplicationFailure("FIDA scheduler", error);
        verifyNoInteractions(heartbeat);
    }

    @Test
    @DisplayName("실패 알림을 보내다 오류가 나도 false를 돌려줘 재시도 예약을 막지 않는다")
    void notification_error_does_not_prevent_retry() {
        doThrow(failure).when(pipeline).process();
        doThrow(new NoClassDefFoundError("missing")).when(notify).notifyApplicationFailure(any(), any());

        assertThat(service.runScheduled()).isFalse();
        assertThatThrownBy(service::runManually).isSameAs(failure); // 원래 실패 원인이 가려지지 않는다
    }

    @Test
    @DisplayName("재시도는 실패한 단계만 돌리고 성공하면 heartbeat를 보낸다")
    void retry_success_pings_heartbeat() {
        service.retryScheduled();

        verify(pipeline).retryFailedSteps();
        verify(pipeline, never()).process();
        verify(heartbeat).ping();
    }

    @Test
    @DisplayName("재시도가 실패하면 재시도 이름으로 알리고 예외를 던지지 않는다")
    void retry_failure_notifies() {
        doThrow(failure).when(pipeline).retryFailedSteps();

        service.retryScheduled();

        verify(notify, times(1)).notifyApplicationFailure("FIDA scheduler 재시도", failure);
        verifyNoInteractions(heartbeat);
    }

    @Test
    @DisplayName("다른 실행이 진행 중이면 수동 실행은 알림 없이 거절된다")
    void manual_is_rejected_while_running() throws Exception {
        whileAnotherRunIsInProgress(() -> {
            assertThatThrownBy(service::runManually).isInstanceOf(RunInProgressException.class);
            verifyNoInteractions(notify);
        });

        verify(pipeline, times(1)).process();
    }

    @Test
    @DisplayName("다른 실행이 진행 중이면 스케줄 실행은 실패로 알리고 false를 돌려준다")
    void scheduled_is_rejected_as_failure_while_running() throws Exception {
        whileAnotherRunIsInProgress(() -> {
            assertThat(service.runScheduled()).isFalse();
            verify(notify).notifyApplicationFailure(eq("FIDA scheduler"), isA(RunInProgressException.class));
        });

        verify(pipeline, times(1)).process();
        verifyNoInteractions(heartbeat);
    }

    @Test
    @DisplayName("다른 실행이 진행 중이면 재시도는 거절되지 않고 끝나기를 기다렸다가 돈다")
    void retry_waits_for_running_execution() throws Exception {
        var retry = new CompletableFuture<?>[1];
        whileAnotherRunIsInProgress(() -> {
            retry[0] = startInBackgroundUntilWaiting(service::retryScheduled);
            verify(pipeline, never()).retryFailedSteps();
        });

        retry[0].get(5, TimeUnit.SECONDS);

        InOrder order = inOrder(pipeline, heartbeat);
        order.verify(pipeline).process();
        order.verify(pipeline).retryFailedSteps();
        order.verify(heartbeat).ping();
        verifyNoInteractions(notify);
    }

    @Test
    @DisplayName("기다리던 재시도가 중단되면 돌지 않고 실패로 알린다")
    void interrupted_retry_is_reported() throws Exception {
        whileAnotherRunIsInProgress(() -> {
            Thread.currentThread().interrupt();
            service.retryScheduled();
            assertThat(Thread.interrupted()).isTrue(); // 중단 신호를 보존한다 (읽으면서 해제)
            verify(notify).notifyApplicationFailure(eq("FIDA scheduler 재시도"), isA(RunInProgressException.class));
        });

        verify(pipeline, never()).retryFailedSteps();
        verifyNoInteractions(heartbeat);
    }

    @Test
    @DisplayName("실행이 실패로 끝나도 다음 실행은 막히지 않는다")
    void next_run_is_allowed_after_failure() {
        doThrow(failure).doNothing().when(pipeline).process();
        assertThatThrownBy(service::runManually).isSameAs(failure);

        assertThat(service.runScheduled()).isTrue();

        verify(notify, never()).notifyApplicationFailure(any(), isA(RunInProgressException.class));
    }

    // 다른 스레드의 수동 실행이 파이프라인 안에 머무는 동안 action을 실행한다
    private void whileAnotherRunIsInProgress(Runnable action) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(pipeline).process();
        var running = CompletableFuture.runAsync(service::runManually);
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            action.run();
        } finally {
            release.countDown();
        }
        running.get(5, TimeUnit.SECONDS);
    }

    // 백그라운드에서 시작하고, 앞 실행을 기다리며 멈출 때까지 지켜본다
    private static CompletableFuture<?> startInBackgroundUntilWaiting(Runnable action) {
        var done = new CompletableFuture<Void>();
        var thread = Thread.ofPlatform().daemon().start(() -> {
            try {
                action.run();
                done.complete(null);
            } catch (Throwable e) {
                done.completeExceptionally(e);
            }
        });
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (thread.getState() != Thread.State.TIMED_WAITING && !done.isDone() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(done).isNotDone();
        return done;
    }
}
