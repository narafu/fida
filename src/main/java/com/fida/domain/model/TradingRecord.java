package com.fida.domain.model;

import java.time.LocalDate;

public record TradingRecord(
        LocalDate date,
        String postTitle,
        String postUrl,
        ParsedOrder order
) {
    // fida가 다루는 종목 — Fanding 매매표가 이 종목 하나만 다룬다 (KISTA 전송 ticker, 알림 표기)
    public static final String TICKER = "SOXL";

    public static TradingRecord of(ScrapedPost post, ParsedOrder order) {
        return new TradingRecord(post.postDate(), post.postTitle(), post.postUrl(), order);
    }
}
