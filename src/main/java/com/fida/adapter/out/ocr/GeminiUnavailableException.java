package com.fida.adapter.out.ocr;

// Gemini 일시 서버 오류(500·502·503·504) — 서버가 회복할 시간을 두고 다시 요청한다
class GeminiUnavailableException extends RetryableOcrException {

    private final int status; // 마지막 응답 상태 코드 — 재시도를 다 쓰면 실패 문구에 쓴다

    GeminiUnavailableException(int status, Throwable cause) {
        super("Gemini API " + status + " 오류", cause);
        this.status = status;
    }

    int status() {
        return status;
    }
}
