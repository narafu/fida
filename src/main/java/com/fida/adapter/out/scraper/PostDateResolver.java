package com.fida.adapter.out.scraper;

import lombok.extern.slf4j.Slf4j;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

// 게시글이 다루는 거래일을 정한다 — 제목의 M/D가 1순위, postDate가 2순위
@Slf4j
final class PostDateResolver {

    private static final Pattern TITLE_DATE_PATTERN = Pattern.compile("(\\d{1,2})/(\\d{1,2})");

    private PostDateResolver() {
    }

    static Optional<LocalDate> resolve(String title, String postDate, LocalDate today) {
        return fromTitle(title, today).or(() -> fromPostDate(postDate));
    }

    // 제목의 M/D에는 연도가 없다 — 작년·올해·내년 중 오늘과 가장 가까운 날로 해석
    // 연말에 다음 해 첫 거래일 글("1/4")을 처리하거나 연초에 지난 연말 글("12/31")을 처리해도 연도가 맞는다
    private static Optional<LocalDate> fromTitle(String title, LocalDate today) {
        if (title == null) return Optional.empty();
        var m = TITLE_DATE_PATTERN.matcher(title);
        if (!m.find()) return Optional.empty();
        int month = Integer.parseInt(m.group(1));
        int day = Integer.parseInt(m.group(2));
        return IntStream.rangeClosed(today.getYear() - 1, today.getYear() + 1)
                .mapToObj(year -> dateOrNull(year, month, day))
                .filter(Objects::nonNull)
                .min(Comparator.comparingLong(candidate -> Math.abs(ChronoUnit.DAYS.between(today, candidate))));
    }

    private static LocalDate dateOrNull(int year, int month, int day) {
        try {
            return LocalDate.of(year, month, day);
        } catch (DateTimeException e) {
            return null;
        }
    }

    // 형식이 잘못되면 날짜를 모르는 것으로 본다
    private static Optional<LocalDate> fromPostDate(String postDate) {
        if (postDate == null) return Optional.empty();
        try {
            return Optional.of(LocalDate.parse(postDate));
        } catch (DateTimeException e) {
            log.warn("postDate 파싱 실패: {}", postDate);
            return Optional.empty();
        }
    }
}
