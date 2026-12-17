package com.fida.domain.exception;

// 최신 게시글이 실행일보다 이른 날짜 — 새 글이 아직 올라오지 않아 스크래퍼가 직전 글을 돌려준 경우
// 스크래퍼 계열 실패로 묶어 스케줄러의 실패 알림·07:20 재시도를 그대로 탄다
public class StalePostException extends ScraperException {
    public StalePostException(String message) {
        super(message);
    }
}
