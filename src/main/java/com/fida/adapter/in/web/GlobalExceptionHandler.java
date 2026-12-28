package com.fida.adapter.in.web;

import com.fida.domain.exception.FidaException;
import com.fida.domain.exception.KistaException;
import com.fida.domain.exception.NotifyException;
import com.fida.domain.exception.OcrException;
import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.exception.RunInProgressException;
import com.fida.domain.exception.ScraperException;
import com.fida.domain.exception.StalePostException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.io.IOException;

// 예외 → HTTP 응답 변환만 한다. 실행 실패의 로그와 텔레그램 알림은 application(TradingRunService)이 이미 남겼다
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    // 실행 실패 → HTTP 상태. sealed 계층이라 새 실패 종류가 생기면 이 switch가 컴파일되지 않아 빠뜨리지 않는다
    @ExceptionHandler(FidaException.class)
    public ProblemDetail handleFida(FidaException ex) {
        return switch (ex) {
            // 다른 실행이 진행 중이라 거절 — 실패가 아니므로 잠시 뒤 결과를 확인하면 된다
            case RunInProgressException e -> problem(HttpStatus.CONFLICT, "Run In Progress", e.getMessage());
            // 새 게시글이 아직 없음 — 스크래퍼 장애가 아니라 원천 데이터가 아직 없는 상태
            case StalePostException e -> problem(HttpStatus.SERVICE_UNAVAILABLE, "No New Post", e.getMessage());
            case ScraperException e -> problem(HttpStatus.SERVICE_UNAVAILABLE, "Scraper Unavailable", e.getMessage());
            // OCR 결과 검증 실패 — 외부 장애가 아닌 처리 불가 데이터라 422
            case OcrValidationException e -> problem(HttpStatus.UNPROCESSABLE_CONTENT, "OCR Result Invalid", e.getMessage());
            case OcrException e -> problem(HttpStatus.SERVICE_UNAVAILABLE, "OCR Failed", e.getMessage());
            case KistaException e -> problem(HttpStatus.SERVICE_UNAVAILABLE, "KISTA Send Failed", e.getMessage());
            // 원인에 전송 대상 정보가 섞일 수 있어 고정 문구만 노출
            case NotifyException e -> problem(HttpStatus.SERVICE_UNAVAILABLE, "Notify Unavailable", "텔레그램 알림 실패");
        };
    }

    // 그 외 예외는 모두 내부 오류 — 원인은 로그에만 남기고 응답에는 고정 문구만 노출
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) throws Exception {
        // Spring MVC 표준 요청 오류·클라이언트 연결 끊김은 다시 던져 DefaultHandlerExceptionResolver가 원래 4xx 상태·헤더로 처리하게 함
        if (ex instanceof ErrorResponse || ex instanceof TypeMismatchException
                || ex instanceof HttpMessageNotReadableException
                || ex instanceof IOException) {
            throw ex;
        }
        log.error("예상하지 못한 예외", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error", "Internal server error");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
