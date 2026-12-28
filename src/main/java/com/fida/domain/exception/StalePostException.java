package com.fida.domain.exception;

// 최신 게시글이 실행일보다 이른 날짜 — 새 글이 아직 올라오지 않아 스크래퍼가 직전 글을 돌려준 경우
// 스크래퍼 장애가 아니라 원천 데이터가 아직 없는 상태라 ScraperException과 나눈다. 실패 알림·07:20 재시도는 똑같이 탄다
public final class StalePostException extends FidaException {
    public StalePostException(String message) {
        super(message);
    }
}
