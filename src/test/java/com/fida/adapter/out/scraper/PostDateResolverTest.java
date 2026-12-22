package com.fida.adapter.out.scraper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PostDateResolver 테스트")
class PostDateResolverTest {

    @Test
    @DisplayName("연초에 전년도 12월 게시글 제목을 처리하면 전년도 날짜로 해석한다")
    void resolve_interprets_far_future_as_previous_year() {
        // 2027-01-01에 "12/31" 제목 처리 → 2027-12-31이 아닌 2026-12-31
        var result = PostDateResolver.resolve("Privacy 12/31 _ SOXL 매매기록", null, LocalDate.of(2027, 1, 1));

        assertThat(result).contains(LocalDate.of(2026, 12, 31));
    }

    @Test
    @DisplayName("연말에 다음 해 첫 거래일 제목을 처리하면 다음 해 날짜로 해석한다")
    void resolve_interprets_early_january_as_next_year() {
        // 2026-12-31(목) 실행, 1/1(금) 휴장·1/2(토)라 다음 거래일 글 제목은 "1/4" → 2026-01-04가 아닌 2027-01-04
        var result = PostDateResolver.resolve("Privacy 1/4 _ SOXL 매매기록", null, LocalDate.of(2026, 12, 31));

        assertThat(result).contains(LocalDate.of(2027, 1, 4));
    }

    @Test
    @DisplayName("제목 날짜가 오늘로부터 6개월 이내면 올해 날짜로 해석한다")
    void resolve_keeps_current_year_for_near_dates() {
        var result = PostDateResolver.resolve("Privacy 7/11 _ SOXL 매매기록", null, LocalDate.of(2026, 7, 10));

        assertThat(result).contains(LocalDate.of(2026, 7, 11));
    }
}
