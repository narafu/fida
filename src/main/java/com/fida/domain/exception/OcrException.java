package com.fida.domain.exception;

// OCR 판독 실패 — OCR 어댑터가 재시도 대상 하위 타입을 둘 수 있게 non-sealed로 연다
public non-sealed class OcrException extends FidaException {
    public OcrException(String message) {
        super(message);
    }

    public OcrException(String message, Throwable cause) {
        super(message, cause);
    }
}
