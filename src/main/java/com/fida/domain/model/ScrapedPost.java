package com.fida.domain.model;

import com.fida.domain.exception.StalePostException;

import java.time.LocalDate;
import java.util.List;

public record ScrapedPost(
        String postTitle,
        LocalDate postDate,
        String postUrl,
        List<byte[]> images
) {

    // 새 글이 아직 없으면 스크래퍼는 직전 글을 돌려준다 — 그대로 처리하면 어제 값이 다시 반영되고 성공으로 끝나 재시도가 돌지 않는다
    // 제목 날짜는 그 글이 다루는 거래일이라 실행일과 같거나 뒤다(토요일 실행은 다음 월요일 글). 실행일보다 이르면 지난 글이다
    public void requireNotOlderThan(LocalDate runDate) {
        if (postDate.isBefore(runDate)) {
            throw new StalePostException("새 게시글 없음: 최신 글 날짜 " + postDate
                    + "가 실행일 " + runDate + "보다 이릅니다 (title=" + postTitle + ", url=" + postUrl + ")");
        }
    }
}
