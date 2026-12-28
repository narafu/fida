package com.fida.domain.exception;

// KISTA 주문 전송 실패 — 실행 실패로 전파해 스케줄러 재시도 대상이 된다
public final class KistaException extends FidaException {
    public KistaException(String message, Throwable cause) {
        super(message, cause);
    }
}
