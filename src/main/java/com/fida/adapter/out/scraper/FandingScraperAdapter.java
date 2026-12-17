package com.fida.adapter.out.scraper;

import com.fida.domain.exception.ScraperException;
import com.fida.domain.model.ScrapedPost;
import com.fida.domain.port.out.ScraperPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

@Slf4j
@Component
@RequiredArgsConstructor
public class FandingScraperAdapter implements ScraperPort {

    // 게시글 본문 이미지 중 매매표 위치 (0-based, 3번째)
    private static final int TRADE_TABLE_IMAGE_INDEX = 2;

    @Value("${fanding.scraper.url}")
    private String scraperUrl;

    private final RestClient scraperRestClient; // 스크래핑 전용 긴 readTimeout 빈 (RestClientConfig)
    private final Clock clock; // 제목 연도 판단 기준(KST 오늘) — ClockConfig

    @Override
    public ScrapedPost scrape() {
        ScrapeResponse response;
        try {
            response = scraperRestClient.get().uri(scraperUrl).retrieve().body(ScrapeResponse.class);
        } catch (HttpStatusCodeException e) {
            throw new ScraperException("playwright-server 호출 실패: " + e.getStatusCode()
                    + " body=" + e.getResponseBodyAsString(), e);
        } catch (RestClientException e) {
            throw new ScraperException("playwright-server 호출 실패: " + e.getMessage(), e);
        }
        validate(response);
        return toScrapedPost(response);
    }

    private void validate(ScrapeResponse response) {
        if (response == null || !response.success()) {
            String error = response != null ? response.error() : "null 응답";
            throw new ScraperException("스크래핑 실패: " + error);
        }
    }

    private ScrapedPost toScrapedPost(ScrapeResponse response) {
        // Privacy 게시글은 3번째 이미지가 매매표 — 4번째 이후(과거 매매표 등)가 붙는 날이 있어 전체 전송 시 OCR이 값을 섞음
        if (response.images() == null || response.images().size() <= TRADE_TABLE_IMAGE_INDEX) {
            int count = response.images() == null ? 0 : response.images().size();
            throw new ScraperException("매매표 이미지(" + (TRADE_TABLE_IMAGE_INDEX + 1) + "번째) 없음: 이미지 " + count + "개");
        }
        List<byte[]> images = List.of(decodeImage(response.images().get(TRADE_TABLE_IMAGE_INDEX)));
        LocalDate today = LocalDate.now(clock);
        LocalDate postDate = resolveDateFromTitle(response.postTitle(), today);
        if (postDate == null) {
            postDate = parsePostDate(response.postDate());
        }
        if (postDate == null) {
            // 오늘로 대신하면 지난 글 검사를 늘 통과해 어제 글이 오늘 매매로 전송될 수 있다
            throw new ScraperException("게시글 날짜 확인 불가(제목·postDate 모두 없음): title="
                    + response.postTitle() + " url=" + response.postUrl());
        }
        return new ScrapedPost(response.postTitle(), postDate, response.postUrl(), images);
    }

    private byte[] decodeImage(ImageData image) {
        if (image == null || image.base64() == null) {
            throw new ScraperException("매매표 이미지 데이터 없음");
        }
        try {
            return Base64.getDecoder().decode(image.base64());
        } catch (IllegalArgumentException e) {
            throw new ScraperException("매매표 이미지 Base64 디코딩 실패", e);
        }
    }

    // 날짜 2순위 — 파싱 불가면 null (제목·postDate 모두 없으면 실패)
    private LocalDate parsePostDate(String postDate) {
        if (postDate == null) return null;
        try {
            return LocalDate.parse(postDate);
        } catch (DateTimeException e) {
            log.warn("postDate 파싱 실패: {}", postDate);
            return null;
        }
    }

    private static final Pattern TITLE_DATE_PATTERN = Pattern.compile("(\\d{1,2})/(\\d{1,2})");

    // 제목의 M/D에는 연도가 없다 — 작년·올해·내년 중 오늘과 가장 가까운 날로 해석
    // 연말에 다음 해 첫 거래일 글("1/4")을 처리하거나 연초에 지난 연말 글("12/31")을 처리해도 연도가 맞는다
    LocalDate resolveDateFromTitle(String title, LocalDate today) {
        if (title == null) return null;
        var m = TITLE_DATE_PATTERN.matcher(title);
        if (!m.find()) return null;
        int month = Integer.parseInt(m.group(1));
        int day = Integer.parseInt(m.group(2));
        return IntStream.rangeClosed(today.getYear() - 1, today.getYear() + 1)
                .mapToObj(year -> dateOrNull(year, month, day))
                .filter(Objects::nonNull)
                .min(Comparator.comparingLong(candidate -> Math.abs(ChronoUnit.DAYS.between(today, candidate))))
                .orElse(null);
    }

    private static LocalDate dateOrNull(int year, int month, int day) {
        try {
            return LocalDate.of(year, month, day);
        } catch (DateTimeException e) {
            return null;
        }
    }

    record ScrapeResponse(boolean success, String postTitle, String postDate,
                          String postUrl, List<ImageData> images, String error) {}

    record ImageData(String base64, String mimeType) {}
}
