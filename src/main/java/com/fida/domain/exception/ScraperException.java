package com.fida.domain.exception;

// 게시글 스크래핑 실패 — 사이드카 호출·응답·이미지·날짜 문제
public final class ScraperException extends FidaException {
    public ScraperException(String message) {
        super(message);
    }

    public ScraperException(String message, Throwable cause) {
        super(message, cause);
    }
}
