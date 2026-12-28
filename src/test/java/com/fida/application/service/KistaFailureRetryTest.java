package com.fida.application.service;

import com.fida.adapter.in.schedule.FandingScheduler;
import com.fida.application.port.output.HeartbeatPort;
import com.fida.application.port.output.KistaPort;
import com.fida.application.port.output.KistaSendResult;
import com.fida.application.port.output.OcrPort;
import com.fida.application.port.output.OcrReading;
import com.fida.application.port.output.OperationsAlertPort;
import com.fida.application.port.output.ScraperPort;
import com.fida.application.port.output.TradeReportPort;
import com.fida.domain.exception.KistaException;
import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.exception.RunInProgressException;
import com.fida.domain.model.OrderItem;
import com.fida.domain.model.ParsedOrder;
import com.fida.domain.model.ScrapedPost;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.TaskScheduler;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 회귀(2026-12 점검 1순위): 07:00 실행에서 KISTA가 응답하지 않으면 예외가 삼켜져 07:20 재시도가 돌지 않던 문제
// 스케줄러(인바운드 어댑터)와 실제 서비스를 포트 목으로만 연결해 "KISTA 실패 → 재시도 예약"을 끝단에서 고정한다
@DisplayName("KISTA 전송 실패 → 스케줄러 재시도 회귀 테스트")
class KistaFailureRetryTest {

    // 포트 목 — 외부 연동 없이 파이프라인 흐름만 검증
    private final ScraperPort scraper = mock(ScraperPort.class);
    private final OcrPort ocr = mock(OcrPort.class);
    // 매매 보고와 운영 알림을 한 목으로 — 텔레그램 어댑터가 두 포트를 함께 구현하는 것과 같다
    interface Notifier extends TradeReportPort, OperationsAlertPort {}

    private final Notifier notify = mock(Notifier.class);
    private final KistaPort kista = mock(KistaPort.class);
    private final HeartbeatPort heartbeat = mock(HeartbeatPort.class);
    private final TaskScheduler taskScheduler = mock(TaskScheduler.class);

    // 게시글 날짜(2026-12-15) 07:00 KST 실행으로 고정 — 지난 글 판정에 걸리지 않게
    private static final Clock RUN_DAY = Clock.fixed(
            ZonedDateTime.of(2026, 12, 15, 7, 0, 0, 0, ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));

    // 실제 서비스 + 실제 스케줄러 조합
    private final TradingRunService service = new TradingRunService(
            new TradingPipeline(scraper, ocr, notify, notify, kista, RUN_DAY), notify, heartbeat);
    private final FandingScheduler scheduler = new FandingScheduler(service, taskScheduler, RUN_DAY);

    @BeforeEach
    void setUp() {
        var post = new ScrapedPost("매매표", LocalDate.of(2026, 12, 15), "https://fanding.kr/1", new byte[]{1});
        when(scraper.scrape()).thenReturn(post);
        when(ocr.analyze(any())).thenReturn(reading(new ParsedOrder(List.of(), List.of(), new BigDecimal("1000"), BigDecimal.ZERO, null, 0)));
    }

    @Test
    @DisplayName("07:00에 KISTA 전송이 실패하면 실패 알림을 1회만 보내고 20분 뒤 재시도를 예약하며 heartbeat는 보내지 않는다")
    void kista_failure_schedules_retry() {
        when(kista.sendOrders(any())).thenThrow(new KistaException("Read timed out", null));

        scheduler.run();

        // 실패 알림 경로는 TradingRunService의 notifyApplicationFailure 하나 — 단계별 알림과 중복되지 않는다
        verify(notify, times(1)).notifyApplicationFailure(eq("FIDA scheduler"), isA(KistaException.class));
        verify(taskScheduler, times(1)).schedule(any(Runnable.class), any(Instant.class));
        verify(heartbeat, never()).ping();
    }

    @Test
    @DisplayName("07:20 재시도에서 KISTA 전송이 성공하면 주문이 전송되고 heartbeat를 1회 보낸다")
    void retry_sends_orders_when_kista_recovers() {
        var savedId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
        when(kista.sendOrders(any()))
                .thenThrow(new KistaException("Read timed out", null))
                .thenReturn(new KistaSendResult.Saved(savedId));
        scheduler.run();
        var retry = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(retry.capture(), any(Instant.class));

        retry.getValue().run();

        verify(kista, times(2)).sendOrders(any());
        verify(notify).notifyKistaSuccess(any(), eq(savedId));
        verify(heartbeat, times(1)).ping();
    }

    @Test
    @DisplayName("OCR 결과가 불완전하면 매매 알림·KISTA를 건너뛰고 OCR 검증 실패로 알리며 07:20 재시도를 예약한다")
    void incomplete_ocr_result_schedules_retry_without_kista() {
        var incomplete = new ParsedOrder(List.of(OrderItem.of(new BigDecimal("26.10"), null)), List.of(),
                new BigDecimal("1000"), BigDecimal.ZERO, null, 0);
        when(ocr.analyze(any())).thenReturn(reading(incomplete));

        scheduler.run();

        verifyNoInteractions(kista);
        verify(notify, never()).notify(any());
        verify(notify).notifyApplicationFailure(eq("FIDA scheduler"), isA(OcrValidationException.class));
        verify(taskScheduler, times(1)).schedule(any(Runnable.class), any(Instant.class));
        verify(heartbeat, never()).ping();
    }

    @Test
    @DisplayName("07:20 재시도는 실패한 KISTA 전송만 다시 하고 스크래핑·OCR·매매 알림은 반복하지 않는다")
    void retry_after_kista_failure_repeats_only_kista() {
        when(kista.sendOrders(any()))
                .thenThrow(new KistaException("Read timed out", null))
                .thenReturn(new KistaSendResult.Saved(UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));
        scheduler.run();
        var retry = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(retry.capture(), any(Instant.class));

        retry.getValue().run();

        verify(scraper, times(1)).scrape();
        verify(ocr, times(1)).analyze(any());
        verify(notify, times(1)).notify(any());
        verify(kista, times(2)).sendOrders(any());
    }

    @Test
    @DisplayName("07:00에 매매 알림만 실패하면 07:20 재시도는 알림만 다시 보내고 KISTA를 다시 보내지 않는다")
    void retry_after_notify_only_failure_resends_only_notify() {
        doThrow(new RuntimeException("알림 실패")).doNothing().when(notify).notify(any());
        when(kista.sendOrders(any()))
                .thenReturn(new KistaSendResult.Saved(UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));
        scheduler.run();
        var retry = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(retry.capture(), any(Instant.class));

        retry.getValue().run();

        verify(notify, times(2)).notify(any());
        verify(kista, times(1)).sendOrders(any());
        verify(notify, never()).notifyKistaAlreadyStored(any());
        verify(notify, never()).notifyApplicationFailure(eq("FIDA scheduler 재시도"), any());
        verify(heartbeat, times(1)).ping();
    }

    @Test
    @DisplayName("수동 실행 중에 07:00이 되면 재시도를 예약하고, 수동 실행이 성공했으면 07:20 재시도는 다시 보내지 않는다")
    void scheduled_run_overlapping_manual_run_is_retried_and_skipped() {
        // 수동 실행이 KISTA로 보내는 도중에 정규 실행이 시작되는 상황
        when(kista.sendOrders(any())).thenAnswer(invocation -> {
            scheduler.run();
            return new KistaSendResult.Saved(UUID.fromString("550e8400-e29b-41d4-a716-446655440000"));
        });

        service.runManually();

        verify(notify, times(1)).notifyApplicationFailure(eq("FIDA scheduler"), isA(RunInProgressException.class));
        var retry = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(retry.capture(), any(Instant.class));

        retry.getValue().run();

        verify(scraper, times(1)).scrape();
        verify(notify, times(1)).notify(any());
        verify(kista, times(1)).sendOrders(any());
        verify(heartbeat, times(1)).ping();
    }

    @Test
    @DisplayName("재시도 대기 중이던 수동 실행이 KISTA에서 실패하면 재시도가 이어서 KISTA 전송만 다시 한다")
    void retry_after_failed_overlapping_manual_run_resends_only_kista() throws Exception {
        var retry = new Thread(service::retryScheduled);
        when(kista.sendOrders(any())).thenAnswer(invocation -> {
            // 수동 실행이 KISTA로 보내는 도중에 07:20 재시도가 시작되고, 수동 실행은 실패로 끝난다
            retry.start();
            retry.join(200);
            throw new KistaException("Read timed out", null);
        }).thenReturn(new KistaSendResult.Saved(UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

        assertThatThrownBy(service::runManually).isInstanceOf(KistaException.class);
        retry.join(5000);

        verify(scraper, times(1)).scrape();
        verify(notify, times(1)).notify(any());
        verify(kista, times(2)).sendOrders(any());
        verify(notify, never()).notifyApplicationFailure(eq("FIDA scheduler 재시도"), any());
        verify(heartbeat, times(1)).ping();
    }

    // 경고 없는 판독 결과
    private static OcrReading reading(ParsedOrder order) {
        return new OcrReading(order, List.of());
    }
}
