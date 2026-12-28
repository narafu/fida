package com.fida.adapter.out.scraper;

import com.fida.application.port.output.ScraperPort;
import com.fida.domain.exception.ScraperException;
import com.fida.domain.model.ScrapedPost;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.LocalDate;

@Slf4j
@Component
@RequiredArgsConstructor
class FandingScraperAdapter implements ScraperPort {

    // 사이드카 HTTP 오류·연결 실패 중 원인을 가리지 못한 경우의 요약
    private static final String SIDECAR_FAILED_SUMMARY = "Fanding 스크래퍼 실패";

    private final RestClient scraperRestClient; // 스크래핑 전용 긴 readTimeout 빈 (RestClientConfig)
    private final ScraperProperties properties;
    private final Clock clock; // 제목 연도 판단 기준(KST 오늘) — ClockConfig

    @Override
    public ScrapedPost scrape() {
        var response = fetch();
        if (response == null) {
            throw new ScraperException("스크래핑 실패: null 응답");
        }
        response.requireSuccess();
        log.info("게시글 {}", response.imageSummary()); // 매매표를 고르기 전에 남겨 이미지가 모자란 날에도 남는다
        byte[] image = response.tradeTableImage();
        // 오늘로 대신하면 지난 글 검사를 늘 통과해 어제 글이 오늘 매매로 전송될 수 있다
        var postDate = PostDateResolver.resolve(response.postTitle(), response.postDate(), LocalDate.now(clock))
                .orElseThrow(() -> new ScraperException("게시글 날짜 확인 불가(제목·postDate 모두 없음): title="
                        + response.postTitle() + " url=" + response.postUrl()));
        return new ScrapedPost(response.postTitle(), postDate, response.postUrl(), image);
    }

    private ScrapeResponse fetch() {
        try {
            return scraperRestClient.get().uri(properties.url()).retrieve().body(ScrapeResponse.class);
        } catch (HttpStatusCodeException e) {
            var body = e.getResponseBodyAsString();
            throw new ScraperException(SidecarFailure.withSummary(failureCode(e), body, SIDECAR_FAILED_SUMMARY,
                    "playwright-server 호출 실패: " + e.getStatusCode() + " body=" + body), e);
        } catch (RestClientException e) {
            throw new ScraperException(SIDECAR_FAILED_SUMMARY + ": playwright-server 호출 실패: " + e.getMessage(), e);
        }
    }

    // 본문이 사이드카 JSON이 아니면 코드 없음으로 본다 — 해석 실패가 원래 HTTP 오류를 가리지 않게 한다
    private static String failureCode(HttpStatusCodeException e) {
        try {
            var response = e.getResponseBodyAs(ScrapeResponse.class);
            return response == null ? null : response.code();
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
