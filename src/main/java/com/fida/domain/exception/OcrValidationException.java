package com.fida.domain.exception;

// OCR 결과가 주문으로 보낼 수 없을 만큼 불완전·모순 — 외부 서비스(Gemini·KISTA) 장애가 아닌 데이터 문제라 OcrException과 구분
public class OcrValidationException extends OcrException {
    public OcrValidationException(String message) {
        super(message);
    }
}
