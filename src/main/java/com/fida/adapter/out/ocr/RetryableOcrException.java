package com.fida.adapter.out.ocr;

import com.fida.domain.exception.OcrException;

// 같은 이미지로 다시 요청하면 회복될 수 있는 실패 — 응답 JSON 형식 오류, 매수·매도 표 구조 오류
class RetryableOcrException extends OcrException {
    RetryableOcrException(String message) {
        super(message);
    }

    RetryableOcrException(String message, Throwable cause) {
        super(message, cause);
    }
}
