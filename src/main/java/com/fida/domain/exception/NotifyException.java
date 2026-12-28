package com.fida.domain.exception;

// 매매 알림 전송 실패 — 재시도 대상 단계의 실패라 전파한다
public final class NotifyException extends FidaException {
    public NotifyException(String message, Throwable cause) {
        super(message, cause);
    }
}
