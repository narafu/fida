package com.fida.adapter.in.web;

import com.fida.application.port.output.NotifyPort;
import com.fida.domain.exception.KistaException;
import com.fida.domain.exception.NotifyException;
import com.fida.domain.exception.OcrException;
import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.exception.StalePostException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@DisplayName("GlobalExceptionHandler 테스트")
class GlobalExceptionHandlerTest {

    private final NotifyPort notifyPort = mock(NotifyPort.class);
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(notifyPort);

    @Test
    @DisplayName("IllegalStateException은 500으로 변환하고 텔레그램 알림을 전송한다")
    void illegalState_returns_500_and_notifies() {
        var detail = handler.handleIllegalState(new IllegalStateException("KISTA 응답이 null입니다"));

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        assertThat(detail.getDetail()).contains("KISTA 응답이 null입니다");
        verify(notifyPort).notifyApplicationFailure(eq("HTTP internal state"), any(IllegalStateException.class));
    }

    @Test
    @DisplayName("StalePostException은 503(No New Post)으로 변환하고 실패 알림을 1회 보낸다")
    void stalePost_returns_503_and_notifies_once() {
        var ex = new StalePostException("새 게시글 없음: 최신 글 날짜 2026-12-14가 실행일 2026-12-15보다 이릅니다");

        var detail = handler.handleStalePost(ex);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
        assertThat(detail.getTitle()).isEqualTo("No New Post");
        verify(notifyPort, times(1)).notifyApplicationFailure("HTTP stale post", ex);
    }

    @Test
    @DisplayName("OcrException은 503으로 변환하고 실패 알림을 1회 보낸다 — OCR 어댑터는 알리지 않는다")
    void ocrException_returns_503_and_notifies_once() {
        var ex = new OcrException("Gemini JSON 파싱 실패");
        var detail = handler.handleOcr(ex);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
        verify(notifyPort, times(1)).notifyApplicationFailure("HTTP OCR", ex);
    }

    @Test
    @DisplayName("OcrValidationException은 KISTA·OCR 장애와 구분해 422로 변환하고 알림을 1회 보낸다")
    void ocrValidationException_returns_422_and_notifies() {
        var ex = new OcrValidationException("OCR 결과 검증 실패(알림·KISTA 전송 보류): currentCycleStart가 없거나 0 이하입니다");

        var detail = handler.handleOcrValidation(ex);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT.value());
        assertThat(detail.getDetail()).contains("OCR 결과 검증 실패");
        verify(notifyPort).notifyApplicationFailure("HTTP OCR validation", ex);
    }

    @Test
    @DisplayName("KistaException은 503으로 변환하고 알림을 1회 보낸다 (서비스는 알리지 않는다)")
    void kistaException_returns_503_and_notifies_once() {
        var ex = new KistaException("KISTA 전송 실패 tradeDate=2026-12-15: Read timed out",
                new RuntimeException("Read timed out"));

        var detail = handler.handleKista(ex);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
        assertThat(detail.getDetail()).contains("KISTA 전송 실패");
        verify(notifyPort).notifyApplicationFailure("HTTP kista", ex);
    }

    @Test
    @DisplayName("NotifyException은 503으로 변환하고 재알림하지 않는다")
    void notifyException_returns_503_without_notify() {
        var detail = handler.handleNotify(new NotifyException("텔레그램 알림 실패", new RuntimeException()));

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
        verifyNoInteractions(notifyPort);
    }

    @Test
    @DisplayName("NotifyException에 KISTA 실패가 suppressed로 붙어 있으면 그 실패를 알린다")
    void notifyException_with_suppressed_failure_notifies() {
        var ex = new NotifyException("텔레그램 알림 실패", null);
        ex.addSuppressed(new KistaException("KISTA 전송 실패 tradeDate=2026-12-15: Read timed out", new RuntimeException()));

        var detail = handler.handleNotify(ex);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
        verify(notifyPort).notifyApplicationFailure("HTTP notify", ex);
    }

    @Test
    @DisplayName("Spring 표준 예외는 기본 리졸버로 다시 던지고 알림하지 않는다")
    void springStandardException_rethrown_without_notify() {
        var notFound = new NoResourceFoundException(HttpMethod.GET, "/missing", "missing");
        var badParam = new MethodArgumentTypeMismatchException("bad", LocalDate.class, "date", null, null);

        assertThatThrownBy(() -> handler.handleUnexpected(notFound)).isSameAs(notFound);
        assertThatThrownBy(() -> handler.handleUnexpected(badParam)).isSameAs(badParam);
        verifyNoInteractions(notifyPort);
    }

    @Test
    @DisplayName("예상 못한 예외는 500으로 변환하고 텔레그램 알림을 전송한다")
    void unexpected_returns_500_and_notifies() throws Exception {
        var detail = handler.handleUnexpected(new RuntimeException("boom"));

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        verify(notifyPort).notifyApplicationFailure(eq("HTTP unexpected"), any(RuntimeException.class));
    }
}
