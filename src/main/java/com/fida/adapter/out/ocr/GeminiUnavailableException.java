package com.fida.adapter.out.ocr;

// Gemini 503 — 서버가 회복할 시간을 두고 다시 요청한다
class GeminiUnavailableException extends RetryableOcrException {
    GeminiUnavailableException(Throwable cause) {
        super("Gemini API 503 오류", cause);
    }
}
