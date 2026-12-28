package com.fida.domain.exception;

// fida 실행 실패의 공통 타입 — sealed라 새 실패 종류를 더하면 HTTP 변환(GlobalExceptionHandler)의 switch가 컴파일 단계에서 빠진 곳을 알려 준다
public abstract sealed class FidaException extends RuntimeException
        permits ScraperException, StalePostException, OcrException, KistaException, NotifyException, RunInProgressException {

    protected FidaException(String message) {
        super(message);
    }

    protected FidaException(String message, Throwable cause) {
        super(message, cause);
    }
}
