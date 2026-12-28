package com.fida.application.service;

import com.fida.application.port.output.KistaPort;
import com.fida.application.port.output.KistaSendResult;
import com.fida.application.port.output.OcrPort;
import com.fida.application.port.output.OcrReading;
import com.fida.application.port.output.OperationsAlertPort;
import com.fida.application.port.output.ScraperPort;
import com.fida.application.port.output.TradeReportPort;
import com.fida.domain.exception.KistaException;
import com.fida.domain.exception.OcrException;
import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.exception.ScraperException;
import com.fida.domain.exception.StalePostException;
import com.fida.domain.model.OrderItem;
import com.fida.domain.model.ParsedOrder;
import com.fida.domain.model.ScrapedPost;
import com.fida.domain.model.TradingRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("TradingPipeline 테스트")
class TradingPipelineTest {

    @Mock ScraperPort scraperPort;
    @Mock OcrPort ocrPort;
    // 매매 보고와 운영 알림을 한 목으로 — 텔레그램 어댑터가 두 포트를 함께 구현하는 것과 같다
    interface Notifier extends TradeReportPort, OperationsAlertPort {}

    @Mock Notifier notifyPort;
    @Mock KistaPort kistaPort;

    // 표본 게시글 날짜(2024-01-15) 07:00 KST에 실행한 것으로 고정
    private static final Clock RUN_DAY = clockAt(2024, 1, 15);

    private static Clock clockAt(int year, int month, int day) {
        var zone = ZoneId.of("Asia/Seoul");
        return Clock.fixed(ZonedDateTime.of(year, month, day, 7, 0, 0, 0, zone).toInstant(), zone);
    }

    private TradingPipeline pipeline(Clock clock) {
        return new TradingPipeline(scraperPort, ocrPort, notifyPort, notifyPort, kistaPort, clock);
    }

    private final ScrapedPost samplePost = new ScrapedPost(
            "매매표", LocalDate.of(2024, 1, 15), "https://fanding.kr/1", new byte[]{1});
    private final ParsedOrder sampleOrder = new ParsedOrder(
            List.of(), List.of(), new BigDecimal("1000"), BigDecimal.ZERO, null, 0);
    // 가격을 못 읽은 매도 행이 섞인 불완전한 OCR 결과
    private final ParsedOrder incompleteOrder = new ParsedOrder(
            List.of(), List.of(OrderItem.of(null, "5")), new BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.TEN, 5);
    private final UUID sampleKistaId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    @Test
    @DisplayName("process()는 scrape → OCR → notify → KISTA 순으로 실행된다")
    void process_executes_full_pipeline_in_order() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(samplePost.image())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);

        pipeline.process();

        var inOrder = inOrder(scraperPort, ocrPort, notifyPort, kistaPort);
        inOrder.verify(scraperPort).scrape();
        inOrder.verify(ocrPort).analyze(samplePost.image());
        inOrder.verify(notifyPort).notify(any(TradingRecord.class));
        inOrder.verify(kistaPort).sendOrders(any(TradingRecord.class));
    }

    @Test
    @DisplayName("notify에 전달되는 TradingRecord는 ScrapedPost의 거래일을 담는다")
    void process_passes_correct_tradingRecord_to_notify() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);

        pipeline.process();

        var captor = ArgumentCaptor.forClass(TradingRecord.class);
        verify(notifyPort).notify(captor.capture());
        assertThat(captor.getValue().date()).isEqualTo(LocalDate.of(2024, 1, 15));
    }

    @Test
    @DisplayName("KistaPort가 주입되면 sendOrders를 호출한다")
    void process_calls_kista_when_present() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);

        pipeline.process();

        verify(kistaPort).sendOrders(any(TradingRecord.class));
    }

    @Test
    @DisplayName("KISTA 전송 실패는 그대로 전파해 스케줄러 재시도 대상이 된다")
    void process_propagates_kista_failure() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        var cause = new KistaException("KISTA 연결 오류", null);
        doThrow(cause).when(kistaPort).sendOrders(any());
        var pipeline = pipeline(RUN_DAY);

        assertThatThrownBy(pipeline::process).isSameAs(cause);

        // 앞 단계(매매 알림)는 KISTA 실패와 무관하게 수행된다
        verify(notifyPort).notify(any());
    }

    @Test
    @DisplayName("KISTA 전송 성공 시 notifyKistaSuccess를 호출한다")
    void process_notifies_kista_success_when_sendOrders_succeeds() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);

        pipeline.process();

        verify(notifyPort).notifyKistaSuccess(any(TradingRecord.class), any());
    }

    @Test
    @DisplayName("KISTA 409(AlreadyStored)는 실패가 아니라 경고 알림만 보내고 정상 종료한다")
    void process_warns_without_failing_when_kista_already_stored() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.AlreadyStored());
        var pipeline = pipeline(RUN_DAY);

        pipeline.process();

        verify(notifyPort).notifyKistaAlreadyStored(any(TradingRecord.class));
        verify(notifyPort, never()).notifyKistaSuccess(any(), any());
    }

    @Test
    @DisplayName("KISTA 전송 실패 시 서비스는 알림을 보내지 않는다 — 실패 알림은 TradingRunService에서 한 번만")
    void process_does_not_notify_when_sendOrders_throws() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        var cause = new KistaException("KISTA 연결 오류", null);
        doThrow(cause).when(kistaPort).sendOrders(any());
        var pipeline = pipeline(RUN_DAY);

        assertThatThrownBy(pipeline::process).isInstanceOf(KistaException.class);

        verify(notifyPort, never()).notifyKistaSuccess(any(), any());
        verify(notifyPort, never()).notifyKistaAlreadyStored(any());
        verify(notifyPort, never()).notifyApplicationFailure(any(), any());
    }

    @Test
    @DisplayName("notify 실패해도 KISTA 전송은 수행하고 notify 예외를 전파한다")
    void process_still_sends_kista_when_notify_fails() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var notifyError = new RuntimeException("알림 실패");
        doThrow(notifyError).when(notifyPort).notify(any());
        var pipeline = pipeline(RUN_DAY);

        assertThatThrownBy(pipeline::process).isSameAs(notifyError);

        verify(kistaPort).sendOrders(any(TradingRecord.class));
    }

    @Test
    @DisplayName("매매 알림과 KISTA가 모두 실패하면 알림 예외를 전파하고 KISTA 예외는 suppressed에 담는다")
    void process_rethrows_notify_error_with_kista_error_suppressed() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        var notifyError = new RuntimeException("알림 실패");
        doThrow(notifyError).when(notifyPort).notify(any());
        doThrow(new KistaException("KISTA 연결 오류", null)).when(kistaPort).sendOrders(any());
        var pipeline = pipeline(RUN_DAY);

        assertThatThrownBy(pipeline::process).isSameAs(notifyError);

        assertThat(notifyError.getSuppressed()).singleElement().isInstanceOf(KistaException.class);
    }

    @Test
    @DisplayName("OCR 결과가 불완전하면 매매 알림·KISTA를 모두 건너뛰고 OcrValidationException을 전파한다")
    void process_blocks_every_step_when_validation_fails() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(incompleteOrder));
        var pipeline = pipeline(RUN_DAY);

        assertThatThrownBy(pipeline::process)
                .isInstanceOf(OcrValidationException.class)
                .hasMessageContaining("가격·수량");

        // 일부만 반영된 상태를 남기지 않는다 — 실패 알림은 TradingRunService가 보낸다
        verifyNoInteractions(notifyPort, kistaPort);
    }

    @Test
    @DisplayName("검증에 걸리면 OCR 판독 경고를 보내지 않는다 — 막히는 날은 실패 알림 한 건만 나간다")
    void process_skips_ocr_warnings_when_validation_fails() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(new OcrReading(incompleteOrder, List.of("경고1", "경고2")));
        var pipeline = pipeline(RUN_DAY);

        assertThatThrownBy(pipeline::process).isInstanceOf(OcrValidationException.class);

        verifyNoInteractions(notifyPort, kistaPort);
    }

    @Test
    @DisplayName("전송될 결과의 OCR 판독 경고는 검증 뒤, 매매 알림 전에 한 번에 묶어 보낸다")
    void process_sends_ocr_warnings_once_after_validation() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(new OcrReading(sampleOrder, List.of("경고1", "경고2")));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));

        pipeline(RUN_DAY).process();

        var inOrder = inOrder(notifyPort, kistaPort);
        inOrder.verify(notifyPort, times(1)).notifyOcrWarnings(List.of("경고1", "경고2"));
        inOrder.verify(notifyPort).notify(any(TradingRecord.class));
        inOrder.verify(kistaPort).sendOrders(any());
    }

    @Test
    @DisplayName("경고가 없으면 OCR 경고 알림을 보내지 않는다")
    void process_skips_ocr_warning_alert_without_warnings() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));

        pipeline(RUN_DAY).process();

        verify(notifyPort, never()).notifyOcrWarnings(any());
    }

    @Test
    @DisplayName("currentCycleStart가 없으면 매매 알림·KISTA 전송 전에 차단한다")
    void process_blocks_steps_when_cycle_start_missing() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(new ParsedOrder(List.of(), List.of(), null, null, null, 0)));
        var pipeline = pipeline(RUN_DAY);

        assertThatThrownBy(pipeline::process)
                .isInstanceOf(OcrValidationException.class)
                .hasMessageContaining("currentCycleStart");

        verifyNoInteractions(notifyPort, kistaPort);
    }

    @Test
    @DisplayName("최신 글 날짜가 실행일보다 이르면 OCR 전에 StalePostException으로 실패한다")
    void process_rejects_post_older_than_run_date() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        var pipeline = pipeline(clockAt(2024, 1, 16));

        assertThatThrownBy(pipeline::process)
                .isInstanceOf(StalePostException.class)
                .hasMessageContaining("2024-01-15")
                .hasMessageContaining("2024-01-16");

        verifyNoInteractions(ocrPort, notifyPort, kistaPort);
    }

    @Test
    @DisplayName("토요일 실행에서 다음 월요일 날짜 글은 새 글로 처리한다")
    void process_accepts_post_dated_after_run_date() {
        // 2024-01-20(토) 실행, 제목은 다음 거래일 1/22(월)
        var mondayPost = new ScrapedPost("Privacy 1/22", LocalDate.of(2024, 1, 22), "https://fanding.kr/2", new byte[]{1});
        when(scraperPort.scrape()).thenReturn(mondayPost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(clockAt(2024, 1, 20));

        pipeline.process();

        verify(kistaPort).sendOrders(any(TradingRecord.class));
    }

    @Test
    @DisplayName("실행일과 같은 날짜 글은 새 글로 처리한다")
    void process_accepts_post_dated_on_run_date() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));

        pipeline(RUN_DAY).process();

        verify(ocrPort).analyze(samplePost.image());
    }

    // ── 07:20 재시도: 실패한 단계만 ──

    @Test
    @DisplayName("KISTA만 실패한 뒤 재시도하면 스크래핑·OCR·매매 알림 없이 KISTA 전송만 다시 한다")
    void retry_resends_only_kista_after_kista_failure() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any()))
                .thenThrow(new KistaException("Read timed out", null))
                .thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);
        assertThatThrownBy(pipeline::process).isInstanceOf(KistaException.class);

        pipeline.retryFailedSteps();

        verify(scraperPort, times(1)).scrape();
        verify(ocrPort, times(1)).analyze(any());
        verify(notifyPort, times(1)).notify(any());
        verify(kistaPort, times(2)).sendOrders(any());
        verify(notifyPort).notifyKistaSuccess(any(), eq(sampleKistaId));
    }

    @Test
    @DisplayName("매매 알림만 실패한 뒤 재시도하면 같은 기록으로 알림만 다시 보내고 KISTA는 다시 보내지 않는다")
    void retry_resends_only_trade_notify_after_notify_failure() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        doThrow(new RuntimeException("알림 실패")).doNothing().when(notifyPort).notify(any());
        var pipeline = pipeline(RUN_DAY);
        assertThatThrownBy(pipeline::process).hasMessage("알림 실패");

        pipeline.retryFailedSteps();

        var records = ArgumentCaptor.forClass(TradingRecord.class);
        verify(notifyPort, times(2)).notify(records.capture());
        assertThat(records.getAllValues().get(1)).isSameAs(records.getAllValues().get(0));
        verify(kistaPort, times(1)).sendOrders(any());
        verify(notifyPort, never()).notifyKistaAlreadyStored(any());
    }

    @Test
    @DisplayName("KISTA 단계에서 시스템 오류(Error)가 나도 재시도는 매매 알림을 반복하지 않고 KISTA만 다시 보낸다")
    void retry_resends_only_kista_after_error() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        var error = new NoClassDefFoundError("missing");
        when(kistaPort.sendOrders(any()))
                .thenThrow(error)
                .thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);
        assertThatThrownBy(pipeline::process).isSameAs(error);

        pipeline.retryFailedSteps();

        verify(ocrPort, times(1)).analyze(any());
        verify(notifyPort, times(1)).notify(any());
        verify(kistaPort, times(2)).sendOrders(any());
    }

    @Test
    @DisplayName("두 단계가 같은 예외 인스턴스를 던져도 원래 예외를 전파한다")
    void same_exception_instance_from_both_steps() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        var shared = new IllegalStateException("shared"); // JVM은 일부 Error 인스턴스를 재사용한다
        doThrow(shared).when(notifyPort).notify(any());
        when(kistaPort.sendOrders(any())).thenThrow(shared);

        assertThatThrownBy(pipeline(RUN_DAY)::process).isSameAs(shared);
    }

    @Test
    @DisplayName("재시도에서도 실패하면 그 단계의 예외를 다시 던지고, 성공한 단계는 반복하지 않는다")
    void retry_rethrows_when_failed_step_fails_again() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        doThrow(new RuntimeException("텔레그램 실패")).when(notifyPort).notify(any());
        when(kistaPort.sendOrders(any()))
                .thenThrow(new KistaException("Read timed out", null))
                .thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);
        assertThatThrownBy(pipeline::process).hasMessage("텔레그램 실패");

        assertThatThrownBy(pipeline::retryFailedSteps).hasMessage("텔레그램 실패");

        verify(notifyPort, times(2)).notify(any());
        verify(kistaPort, times(2)).sendOrders(any());

        // 다음 재시도는 여전히 실패한 매매 알림만 다시 보낸다 — 성공한 KISTA는 반복하지 않는다
        assertThatThrownBy(pipeline::retryFailedSteps).hasMessage("텔레그램 실패");
        verify(kistaPort, times(2)).sendOrders(any());
    }

    @Test
    @DisplayName("OCR 단계에서 실패했으면 재시도는 스크래핑부터 전체를 다시 실행한다")
    void retry_runs_full_pipeline_when_failure_was_before_steps() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any()))
                .thenThrow(new OcrException("Gemini 응답 없음"))
                .thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);
        assertThatThrownBy(pipeline::process).isInstanceOf(OcrException.class);

        pipeline.retryFailedSteps();

        verify(scraperPort, times(2)).scrape();
        verify(ocrPort, times(2)).analyze(any());
        verify(notifyPort, times(1)).notify(any());
        verify(kistaPort, times(1)).sendOrders(any());
    }

    @Test
    @DisplayName("실패 상태가 다른 날 것이면 재시도는 그 기록을 쓰지 않고 전체를 다시 실행한다")
    void retry_ignores_failed_run_from_another_day() {
        var clock = new MovableClock(RUN_DAY.instant());
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenThrow(new KistaException("Read timed out", null));
        var pipeline = pipeline(clock);
        assertThatThrownBy(pipeline::process).isInstanceOf(KistaException.class);
        clock.set(clockAt(2024, 1, 16).instant());

        // 다음 날 전체 실행 → 같은 글(1/15)은 지난 글이라 OCR 전에 실패
        assertThatThrownBy(pipeline::retryFailedSteps).isInstanceOf(StalePostException.class);

        verify(scraperPort, times(2)).scrape();
        verify(kistaPort, times(1)).sendOrders(any());
    }

    @Test
    @DisplayName("07:00 실패 뒤 수동 실행이 성공했으면 재시도는 아무 포트도 호출하지 않는다")
    void retry_does_nothing_when_manual_run_already_recovered() {
        when(scraperPort.scrape())
                .thenThrow(new ScraperException("스크래핑 실패"))
                .thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);
        assertThatThrownBy(pipeline::process).isInstanceOf(ScraperException.class);
        pipeline.process();
        clearInvocations(scraperPort, ocrPort, notifyPort, kistaPort);

        pipeline.retryFailedSteps();

        verifyNoInteractions(scraperPort, ocrPort, notifyPort, kistaPort);
    }

    @Test
    @DisplayName("성공 뒤 다시 실행한 process()가 스크래핑에서 실패했으면 재시도는 전체를 다시 실행한다")
    void retry_runs_full_pipeline_when_later_process_failed_before_steps() {
        when(scraperPort.scrape())
                .thenReturn(samplePost)
                .thenThrow(new ScraperException("스크래핑 실패"))
                .thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);
        pipeline.process();
        assertThatThrownBy(pipeline::process).isInstanceOf(ScraperException.class);

        pipeline.retryFailedSteps();

        verify(scraperPort, times(3)).scrape();
        verify(ocrPort, times(2)).analyze(any());
        verify(notifyPort, times(2)).notify(any());
        verify(kistaPort, times(2)).sendOrders(any());
    }

    @Test
    @DisplayName("실패한 단계만 다시 돌린 재시도가 성공한 뒤에는 다음 재시도가 아무것도 하지 않는다")
    void retry_after_successful_partial_retry_does_nothing() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(reading(sampleOrder));
        when(kistaPort.sendOrders(any()))
                .thenThrow(new KistaException("Read timed out", null))
                .thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var pipeline = pipeline(RUN_DAY);
        assertThatThrownBy(pipeline::process).isInstanceOf(KistaException.class);
        pipeline.retryFailedSteps();
        clearInvocations(scraperPort, ocrPort, notifyPort, kistaPort);

        pipeline.retryFailedSteps();

        verifyNoInteractions(scraperPort, ocrPort, notifyPort, kistaPort);
    }

    // 실패 상태의 날짜 비교를 검증하려고 실행 중에 시각을 옮길 수 있는 시계
    private static final class MovableClock extends Clock {
        private final AtomicReference<Instant> now;

        MovableClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Seoul");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    // 경고 없는 판독 결과
    private static OcrReading reading(ParsedOrder order) {
        return new OcrReading(order, List.of());
    }
}
