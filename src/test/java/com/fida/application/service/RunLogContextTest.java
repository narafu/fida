package com.fida.application.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.filter.Filter;
import ch.qos.logback.core.read.ListAppender;
import ch.qos.logback.core.spi.FilterReply;
import com.fida.application.port.output.HeartbeatPort;
import com.fida.application.port.output.OperationsAlertPort;
import com.fida.domain.exception.RunInProgressException;
import com.fida.domain.exception.ScraperException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

// 로거에 appender를 붙였다 떼므로 다른 테스트와 겹쳐 돌지 않게 한다 — 겹치면 OutputCapture를 쓰는 테스트가 로그를 놓쳤다
@Isolated
@DisplayName("실행 ID 로그 표시 테스트")
class RunLogContextTest {

    private final TradingPipeline pipeline = mock(TradingPipeline.class);
    private final OperationsAlertPort alerts = mock(OperationsAlertPort.class);
    private final HeartbeatPort heartbeat = mock(HeartbeatPort.class);
    private final TradingRunService service = new TradingRunService(pipeline, alerts, heartbeat);

    // TradingRunService 로그를 이 테스트 스레드 것만 모은다 — 병렬 테스트의 다른 실행 로그가 섞이지 않게
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger serviceLogger = (Logger) LoggerFactory.getLogger(TradingRunService.class);
    private final String threadName = Thread.currentThread().getName();

    @BeforeEach
    void attachAppender() {
        appender.addFilter(new Filter<>() {
            @Override
            public FilterReply decide(ILoggingEvent event) {
                return event.getThreadName().equals(threadName)
                        ? FilterReply.NEUTRAL : FilterReply.DENY;
            }
        });
        appender.start();
        serviceLogger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        serviceLogger.detachAppender(appender);
        MDC.clear();
    }

    @Test
    @DisplayName("실행 중에는 실행 ID 8자리와 경로가 붙고, 성공한 뒤에는 지워진다")
    void run_context_is_set_during_run_and_cleared_after_success() {
        var during = new AtomicReference<Map<String, String>>();
        doAnswer(invocation -> {
            during.set(MDC.getCopyOfContextMap());
            return null;
        }).when(pipeline).process();

        assertThat(service.runScheduled()).isTrue();

        assertThat(during.get()).containsEntry(RunLogContext.TRIGGER, "SCHEDULED");
        assertThat(during.get().get(RunLogContext.RUN_ID)).hasSize(8);
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    @DisplayName("실패 로그에 실행 ID가 붙고, 알림까지 보낸 뒤 지워진다")
    void failure_log_carries_run_id_and_context_is_cleared() {
        doThrow(new ScraperException("스크래핑 실패")).when(pipeline).process();
        var duringAlert = new AtomicReference<String>();
        doAnswer(invocation -> {
            duringAlert.set(MDC.get(RunLogContext.RUN_ID));
            return null;
        }).when(alerts).notifyApplicationFailure(any(), any());

        assertThatThrownBy(service::runManually).isInstanceOf(ScraperException.class);

        var failureLog = appender.list.stream()
                .filter(event -> event.getFormattedMessage().equals("수동 실행 실패"))
                .findFirst().orElseThrow();
        assertThat(failureLog.getMDCPropertyMap()).containsEntry(RunLogContext.TRIGGER, "MANUAL");
        assertThat(failureLog.getMDCPropertyMap().get(RunLogContext.RUN_ID)).hasSize(8).isEqualTo(duringAlert.get());
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    @DisplayName("재시도 실패도 같은 방식으로 표시하고 지운다")
    void retry_failure_is_marked_and_cleared() {
        doThrow(new ScraperException("스크래핑 실패")).when(pipeline).retryFailedSteps();

        service.retryScheduled();

        var failureLog = appender.list.stream()
                .filter(event -> event.getFormattedMessage().equals("FIDA scheduler 재시도 실패"))
                .findFirst().orElseThrow();
        assertThat(failureLog.getMDCPropertyMap()).containsEntry(RunLogContext.TRIGGER, "SCHEDULED_RETRY");
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    @DisplayName("자리를 잡지 못해 거절된 실행에는 표시를 붙이지 않는다")
    void rejected_run_has_no_context() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).doNothing().when(pipeline).process();
        var running = CompletableFuture.runAsync(service::runManually);
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(service::runManually).isInstanceOf(RunInProgressException.class);

        var rejectionLog = appender.list.stream()
                .filter(event -> event.getFormattedMessage().startsWith("수동 실행 거절"))
                .findFirst().orElseThrow();
        assertThat(rejectionLog.getMDCPropertyMap()).doesNotContainKey(RunLogContext.RUN_ID);
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
        release.countDown();
        running.get(5, TimeUnit.SECONDS);
    }
}
