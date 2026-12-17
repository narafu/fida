package com.fida.application.service;

import com.fida.domain.exception.KistaException;
import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.exception.StalePostException;
import com.fida.domain.model.KistaSendResult;
import com.fida.domain.model.OrderItem;
import com.fida.domain.model.ParsedOrder;
import com.fida.domain.model.ScrapedPost;
import com.fida.domain.model.TradingRecord;
import com.fida.domain.port.out.KistaPort;
import com.fida.domain.port.out.NotifyPort;
import com.fida.domain.port.out.OcrPort;
import com.fida.domain.port.out.ScraperPort;
import com.fida.domain.port.out.SheetPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("TradingRecordService 테스트")
class TradingRecordServiceTest {

    @Mock ScraperPort scraperPort;
    @Mock OcrPort ocrPort;
    @Mock SheetPort sheetPort;
    @Mock NotifyPort notifyPort;
    @Mock KistaPort kistaPort;

    // 표본 게시글 날짜(2024-01-15) 07:00 KST에 실행한 것으로 고정
    private static final Clock RUN_DAY = clockAt(2024, 1, 15);

    private static Clock clockAt(int year, int month, int day) {
        var zone = ZoneId.of("Asia/Seoul");
        return Clock.fixed(ZonedDateTime.of(year, month, day, 7, 0, 0, 0, zone).toInstant(), zone);
    }

    private final ScrapedPost samplePost = new ScrapedPost(
            "매매표", LocalDate.of(2024, 1, 15), "https://fanding.kr/1", List.of(new byte[]{1}));
    private final ParsedOrder sampleOrder = new ParsedOrder(
            List.of(), List.of(), new BigDecimal("1000"), null, null, 0);
    // 가격을 못 읽은 매도 행이 섞인 불완전한 OCR 결과
    private final ParsedOrder incompleteOrder = new ParsedOrder(
            List.of(), List.of(new OrderItem(null, "5")), new BigDecimal("1000"), null, null, 5);
    private final UUID sampleKistaId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    @Test
    @DisplayName("process()는 scrape → OCR → sheet 업데이트 → notify 순으로 실행된다")
    void process_executes_full_pipeline_in_order() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(samplePost.images())).thenReturn(sampleOrder);
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        service.process();

        var inOrder = inOrder(scraperPort, ocrPort, sheetPort, notifyPort);
        inOrder.verify(scraperPort).scrape();
        inOrder.verify(ocrPort).analyze(samplePost.images());
        inOrder.verify(sheetPort).update(any(TradingRecord.class));
        inOrder.verify(notifyPort).notify(any(TradingRecord.class));
    }

    @Test
    @DisplayName("sheet와 notify에 전달되는 TradingRecord는 ScrapedPost 정보를 담는다")
    void process_passes_correct_tradingRecord_to_sheet_and_notify() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        service.process();

        var captor = ArgumentCaptor.forClass(TradingRecord.class);
        verify(sheetPort).update(captor.capture());
        assertThat(captor.getValue().postTitle()).isEqualTo("매매표");
        assertThat(captor.getValue().date()).isEqualTo(LocalDate.of(2024, 1, 15));
    }

    @Test
    @DisplayName("KistaPort가 주입되면 sendOrders를 호출한다")
    void process_calls_kista_when_present() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        service.process();

        verify(kistaPort).sendOrders(any(TradingRecord.class));
    }

    @Test
    @DisplayName("KISTA 전송 실패는 KistaException(원인 보존)으로 전파해 스케줄러 재시도 대상이 된다")
    void process_propagates_kista_failure_as_kistaException() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        var cause = new RuntimeException("KISTA 연결 오류");
        doThrow(cause).when(kistaPort).sendOrders(any());
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        assertThatThrownBy(service::process)
                .isInstanceOf(KistaException.class)
                .hasCause(cause)
                .hasMessageContaining("2024-01-15")
                .hasMessageContaining("KISTA 연결 오류");

        // 앞 단계(시트·매매 알림)는 KISTA 실패와 무관하게 수행된다
        verify(sheetPort).update(any());
        verify(notifyPort).notify(any());
    }

    @Test
    @DisplayName("KISTA 전송 성공 시 notifyKistaSuccess를 호출한다")
    void process_notifies_kista_success_when_sendOrders_succeeds() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        service.process();

        verify(notifyPort).notifyKistaSuccess(any(TradingRecord.class), any());
    }

    @Test
    @DisplayName("KISTA 409(AlreadyStored)는 실패가 아니라 경고 알림만 보내고 정상 종료한다")
    void process_warns_without_failing_when_kista_already_stored() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.AlreadyStored());
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        service.process();

        verify(notifyPort).notifyKistaAlreadyStored(any(TradingRecord.class));
        verify(notifyPort, never()).notifyKistaSuccess(any(), any());
    }

    @Test
    @DisplayName("KISTA 전송 실패 시 서비스는 알림을 보내지 않는다 — 실패 알림은 호출 최상위에서 한 번만")
    void process_does_not_notify_when_sendOrders_throws() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        var cause = new RuntimeException("KISTA 연결 오류");
        doThrow(cause).when(kistaPort).sendOrders(any());
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        assertThatThrownBy(service::process).isInstanceOf(KistaException.class);

        verify(notifyPort, never()).notifyKistaSuccess(any(), any());
        verify(notifyPort, never()).notifyKistaAlreadyStored(any());
        verify(notifyPort, never()).notifyApplicationFailure(any(), any());
    }

    @Test
    @DisplayName("sheet.update는 KISTA 결과에 관계없이 항상 먼저 완료된다")
    void process_sheet_update_always_precedes_kista() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        doThrow(new RuntimeException("KISTA 오류")).when(kistaPort).sendOrders(any());
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        assertThatThrownBy(service::process).isInstanceOf(KistaException.class);

        var inOrder = inOrder(sheetPort, kistaPort);
        inOrder.verify(sheetPort).update(any());
        inOrder.verify(kistaPort).sendOrders(any());
    }

    @Test
    @DisplayName("sheet.update 실패해도 notify와 KISTA 전송은 수행하고 sheet 예외를 전파한다")
    void process_still_notifies_and_sends_kista_when_sheet_fails() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var sheetError = new RuntimeException("시트 실패");
        doThrow(sheetError).when(sheetPort).update(any());
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        assertThatThrownBy(service::process).isSameAs(sheetError);

        verify(notifyPort).notify(any(TradingRecord.class));
        verify(kistaPort).sendOrders(any(TradingRecord.class));
    }

    @Test
    @DisplayName("notify 실패해도 KISTA 전송은 수행하고 notify 예외를 전파한다")
    void process_still_sends_kista_when_notify_fails() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var notifyError = new RuntimeException("알림 실패");
        doThrow(notifyError).when(notifyPort).notify(any());
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        assertThatThrownBy(service::process).isSameAs(notifyError);

        verify(sheetPort).update(any(TradingRecord.class));
        verify(kistaPort).sendOrders(any(TradingRecord.class));
    }

    @Test
    @DisplayName("sheet와 notify 모두 실패하면 sheet 예외를 전파하고 notify 예외는 suppressed에 담는다")
    void process_rethrows_sheet_error_with_notify_error_suppressed() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var sheetError = new RuntimeException("시트 실패");
        var notifyError = new RuntimeException("알림 실패");
        doThrow(sheetError).when(sheetPort).update(any());
        doThrow(notifyError).when(notifyPort).notify(any());
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        assertThatThrownBy(service::process).isSameAs(sheetError);

        assertThat(sheetError.getSuppressed()).containsExactly(notifyError);
        verify(kistaPort).sendOrders(any(TradingRecord.class));
    }

    @Test
    @DisplayName("시트와 KISTA가 모두 실패하면 시트 예외를 전파하고 KISTA 예외는 suppressed에 담는다")
    void process_rethrows_sheet_error_with_kista_error_suppressed() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        var sheetError = new RuntimeException("시트 실패");
        doThrow(sheetError).when(sheetPort).update(any());
        doThrow(new RuntimeException("KISTA 연결 오류")).when(kistaPort).sendOrders(any());
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        assertThatThrownBy(service::process).isSameAs(sheetError);

        assertThat(sheetError.getSuppressed()).singleElement().isInstanceOf(KistaException.class);
    }

    @Test
    @DisplayName("OCR 결과가 불완전하면 시트·매매 알림·KISTA를 모두 건너뛰고 OcrValidationException을 전파한다")
    void process_blocks_every_step_when_validation_fails() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(incompleteOrder);
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        assertThatThrownBy(service::process)
                .isInstanceOf(OcrValidationException.class)
                .hasMessageContaining("가격·수량");

        // 일부만 반영된 상태를 남기지 않는다 — 실패 알림은 호출 최상위가 보낸다
        verifyNoInteractions(sheetPort, notifyPort, kistaPort);
    }

    @Test
    @DisplayName("currentCycleStart가 없으면 A8을 덮어쓰지 않도록 시트 기록 전에 차단한다")
    void process_does_not_touch_sheet_when_cycle_start_missing() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        when(ocrPort.analyze(any())).thenReturn(new ParsedOrder(List.of(), List.of(), null, null, null, 0));
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, RUN_DAY);

        assertThatThrownBy(service::process)
                .isInstanceOf(OcrValidationException.class)
                .hasMessageContaining("currentCycleStart");

        verifyNoInteractions(sheetPort);
    }

    @Test
    @DisplayName("최신 글 날짜가 실행일보다 이르면 OCR 전에 StalePostException으로 실패한다")
    void process_rejects_post_older_than_run_date() {
        when(scraperPort.scrape()).thenReturn(samplePost);
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, clockAt(2024, 1, 16));

        assertThatThrownBy(service::process)
                .isInstanceOf(StalePostException.class)
                .hasMessageContaining("2024-01-15")
                .hasMessageContaining("2024-01-16");

        verifyNoInteractions(ocrPort, sheetPort, notifyPort, kistaPort);
    }

    @Test
    @DisplayName("토요일 실행에서 다음 월요일 날짜 글은 새 글로 처리한다")
    void process_accepts_post_dated_after_run_date() {
        // 2024-01-20(토) 실행, 제목은 다음 거래일 1/22(월)
        var mondayPost = new ScrapedPost("Privacy 1/22", LocalDate.of(2024, 1, 22), "https://fanding.kr/2", List.of(new byte[]{1}));
        when(scraperPort.scrape()).thenReturn(mondayPost);
        when(ocrPort.analyze(any())).thenReturn(sampleOrder);
        when(kistaPort.sendOrders(any())).thenReturn(new KistaSendResult.Saved(sampleKistaId));
        var service = new TradingRecordService(scraperPort, ocrPort, sheetPort, notifyPort, kistaPort, clockAt(2024, 1, 20));

        service.process();

        verify(kistaPort).sendOrders(any(TradingRecord.class));
    }
}
