package com.fida.domain.exception;

// OCR 결과가 주문으로 보낼 수 없을 만큼 불완전·모순 — 외부 서비스(Gemini·KISTA) 장애가 아닌 데이터 문제라 OcrException과 구분
public final class OcrValidationException extends OcrException {
    // 알림 사유 앞부분 — 텔레그램이 180자에서 자르므로 원인과 조치를 맨 앞에 둔다
    private static final String PREFIX = "OCR 결과 검증 실패(알림·KISTA 전송 보류): ";

    public OcrValidationException(String reason) {
        super(PREFIX + reason);
    }
}
