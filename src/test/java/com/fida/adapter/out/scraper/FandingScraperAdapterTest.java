package com.fida.adapter.out.scraper;

import com.fida.domain.exception.ScraperException;
import com.fida.domain.model.ScrapedPost;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("FandingScraperAdapter 테스트")
class FandingScraperAdapterTest {

    private static final String SCRAPER_URL = "http://playwright-server:3000/scrape";

    // 2026-12-15(화) 07:00 KST 실행으로 고정
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);
    private static final Clock CLOCK = Clock.fixed(TODAY.atTime(7, 0).atZone(KST).toInstant(), KST);

    private MockRestServiceServer mockServer;
    private FandingScraperAdapter adapter;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        adapter = new FandingScraperAdapter(builder.build(), CLOCK);
        ReflectionTestUtils.setField(adapter, "scraperUrl", SCRAPER_URL);
    }

    @Test
    @DisplayName("성공 응답 시 ScrapedPost를 올바르게 파싱한다")
    void scrape_parses_success_response() {
        byte[] imageBytes = {10, 20, 30};
        String base64 = Base64.getEncoder().encodeToString(imageBytes);
        String json = """
                {
                  "success": true,
                  "postTitle": "매매표 2024-01-15",
                  "postDate": "2024-01-15",
                  "postUrl": "https://fanding.kr/post/1",
                  "images": [{"base64": "%1$s"}, {"base64": "%1$s"}, {"base64": "%1$s"}]
                }
                """.formatted(base64);

        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        ScrapedPost result = adapter.scrape();

        assertThat(result.postTitle()).isEqualTo("매매표 2024-01-15");
        assertThat(result.postDate().toString()).isEqualTo("2024-01-15");
        assertThat(result.postUrl()).isEqualTo("https://fanding.kr/post/1");
        assertThat(result.images()).hasSize(1);
        assertThat(result.images().get(0)).isEqualTo(imageBytes);
        mockServer.verify();
    }

    @Test
    @DisplayName("이미지가 4개여도 3번째 매매표 이미지만 사용한다")
    void scrape_uses_only_third_image_when_extra_images_attached() {
        String[] base64s = java.util.stream.IntStream.rangeClosed(1, 4)
                .mapToObj(i -> Base64.getEncoder().encodeToString(new byte[]{(byte) i}))
                .toArray(String[]::new);
        String json = """
                {
                  "success": true,
                  "postTitle": "Privacy 10/29 낮기준",
                  "postUrl": "https://fanding.kr/post/5",
                  "images": [{"base64": "%s"}, {"base64": "%s"}, {"base64": "%s"}, {"base64": "%s"}]
                }
                """.formatted((Object[]) base64s);

        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        ScrapedPost result = adapter.scrape();

        assertThat(result.images()).hasSize(1);
        assertThat(result.images().get(0)).isEqualTo(new byte[]{3});
    }

    @Test
    @DisplayName("이미지가 3개 미만이면 ScraperException을 던진다")
    void scrape_throws_when_trade_table_image_missing() {
        String json = """
                {
                  "success": true,
                  "postTitle": "Privacy 10/29 낮기준",
                  "postUrl": "https://fanding.kr/post/6",
                  "images": [{"base64": "AQ=="}, {"base64": "Ag=="}]
                }
                """;

        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.scrape())
                .isInstanceOf(ScraperException.class)
                .hasMessageContaining("이미지 2개");
    }

    @Test
    @DisplayName("success=false 응답 시 ScraperException을 던진다")
    void scrape_throws_on_failure_response() {
        String json = """
                {"success": false, "error": "로그인 실패"}
                """;

        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.scrape())
                .isInstanceOf(ScraperException.class)
                .hasMessage("Fanding 로그인 실패: 로그인 실패");
    }

    @Test
    @DisplayName("문구로 원인을 가리지 못한 success=false 응답은 '스크래핑 실패' 요약을 붙인다")
    void scrape_prefixes_generic_summary_on_unclassified_failure_response() {
        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess("""
                        {"success": false, "error": "timeout"}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.scrape())
                .isInstanceOf(ScraperException.class)
                .hasMessage("스크래핑 실패: timeout");
    }

    @Test
    @DisplayName("HTTP 500 응답 시 ScraperException을 던진다")
    void scrape_throws_on_server_error() {
        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withServerError());

        assertThatThrownBy(() -> adapter.scrape())
                .isInstanceOf(ScraperException.class)
                .message().startsWith("Fanding 스크래퍼 실패: playwright-server 호출 실패: 500");
    }

    @Test
    @DisplayName("HTTP 500 응답 본문은 ScraperException 메시지에 포함된다")
    void scrape_includes_server_error_body_in_exception_message() {
        String body = """
                {"success":false,"error":"Command failed","stdout":"{\\"success\\":false,\\"error\\":\\"로그인 실패\\"}","stderr":"trace"}
                """;
        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body));

        assertThatThrownBy(() -> adapter.scrape())
                .isInstanceOf(ScraperException.class)
                .hasMessageStartingWith("Fanding 로그인 실패: playwright-server 호출 실패: 500")
                .hasMessageContaining("stderr");
    }

    @Test
    @DisplayName("사이드카 오류 문구로 요약을 골라 메시지 맨 앞에 붙인다 — 브라우저 기동 실패가 가장 먼저")
    void withSummary_prefixes_summary_chosen_from_sidecar_error() {
        var fallback = "Fanding 스크래퍼 실패";
        assertThat(FandingScraperAdapter.withSummary("Failed to launch the browser process! 로그인 실패", fallback, "상세"))
                .isEqualTo("브라우저 실행 실패 (Chromium/Puppeteer): 상세");
        assertThat(FandingScraperAdapter.withSummary("로그인 실패: 자격증명을 확인하세요.", fallback, "상세"))
                .isEqualTo("Fanding 로그인 실패: 상세");
        assertThat(FandingScraperAdapter.withSummary("게시글 본문에서 이미지를 찾을 수 없습니다.", fallback, "상세"))
                .isEqualTo("Fanding 게시글 이미지 없음: 상세");
        assertThat(FandingScraperAdapter.withSummary("timeout", fallback, "상세")).isEqualTo("Fanding 스크래퍼 실패: 상세");
        assertThat(FandingScraperAdapter.withSummary(null, fallback, "상세")).isEqualTo("Fanding 스크래퍼 실패: 상세");
    }

    @Test
    @DisplayName("제목에 M/D 패턴 있으면 postDate보다 제목 날짜를 우선한다")
    void scrape_prefers_title_date_over_postDate() {
        byte[] imageBytes = {10, 20, 30};
        String base64 = Base64.getEncoder().encodeToString(imageBytes);
        String json = """
                {
                  "success": true,
                  "postTitle": "Privacy 12/16 _ SOXL 매매기록",
                  "postDate": "2026-12-15",
                  "postUrl": "https://fanding.kr/post/2",
                  "images": [{"base64": "%1$s"}, {"base64": "%1$s"}, {"base64": "%1$s"}]
                }
                """.formatted(base64);

        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        ScrapedPost result = adapter.scrape();

        assertThat(result.postDate()).isEqualTo(LocalDate.of(2026, 12, 16));
    }

    @Test
    @DisplayName("제목에 M/D 패턴 없으면 postDate를 사용한다")
    void scrape_falls_back_to_postDate_when_no_title_date() {
        byte[] imageBytes = {10, 20, 30};
        String base64 = Base64.getEncoder().encodeToString(imageBytes);
        String json = """
                {
                  "success": true,
                  "postTitle": "SOXL 매매기록",
                  "postDate": "2026-05-06",
                  "postUrl": "https://fanding.kr/post/3",
                  "images": [{"base64": "%1$s"}, {"base64": "%1$s"}, {"base64": "%1$s"}]
                }
                """.formatted(base64);

        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        ScrapedPost result = adapter.scrape();

        assertThat(result.postDate()).isEqualTo(LocalDate.of(2026, 5, 6));
    }

    @Test
    @DisplayName("제목에 M/D 없고 postDate도 없으면 ScraperException을 던진다 (오늘로 대신하지 않음)")
    void scrape_throws_when_no_date_available() {
        byte[] imageBytes = {10, 20, 30};
        String base64 = Base64.getEncoder().encodeToString(imageBytes);
        String json = """
                {
                  "success": true,
                  "postTitle": "SOXL 매매기록",
                  "postUrl": "https://fanding.kr/post/4",
                  "images": [{"base64": "%1$s"}, {"base64": "%1$s"}, {"base64": "%1$s"}]
                }
                """.formatted(base64);

        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.scrape())
                .isInstanceOf(ScraperException.class)
                .hasMessageContaining("날짜 확인 불가")
                .hasMessageContaining("SOXL 매매기록")
                .hasMessageContaining("https://fanding.kr/post/4");
    }

    @Test
    @DisplayName("연초에 전년도 12월 게시글 제목을 처리하면 전년도 날짜로 해석한다")
    void resolveDateFromTitle_interprets_far_future_as_previous_year() {
        // 2027-01-01에 "12/31" 제목 처리 → 2027-12-31이 아닌 2026-12-31
        var result = adapter.resolveDateFromTitle("Privacy 12/31 _ SOXL 매매기록", LocalDate.of(2027, 1, 1));

        assertThat(result).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    @Test
    @DisplayName("연말에 다음 해 첫 거래일 제목을 처리하면 다음 해 날짜로 해석한다")
    void resolveDateFromTitle_interprets_early_january_as_next_year() {
        // 2026-12-31(목) 실행, 1/1(금) 휴장·1/2(토)라 다음 거래일 글 제목은 "1/4" → 2026-01-04가 아닌 2027-01-04
        var result = adapter.resolveDateFromTitle("Privacy 1/4 _ SOXL 매매기록", LocalDate.of(2026, 12, 31));

        assertThat(result).isEqualTo(LocalDate.of(2027, 1, 4));
    }

    @Test
    @DisplayName("제목 날짜가 오늘로부터 6개월 이내면 올해 날짜로 해석한다")
    void resolveDateFromTitle_keeps_current_year_for_near_dates() {
        var result = adapter.resolveDateFromTitle("Privacy 7/11 _ SOXL 매매기록", LocalDate.of(2026, 7, 10));

        assertThat(result).isEqualTo(LocalDate.of(2026, 7, 11));
    }

    @Test
    @DisplayName("매매표 이미지 Base64가 손상되면 ScraperException을 던진다")
    void scrape_throws_on_invalid_base64() {
        String json = """
                {"success": true, "postTitle": "Privacy 10/29", "postUrl": "https://fanding.kr/post/1",
                 "images": [{"base64": "QQ=="}, {"base64": "QQ=="}, {"base64": "!!!"}]}
                """;
        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.scrape())
                .isInstanceOf(ScraperException.class)
                .hasMessageContaining("Base64");
    }

    @Test
    @DisplayName("제목에 M/D 없고 postDate 형식이 잘못되면 ScraperException을 던진다")
    void scrape_throws_when_postDate_unparseable_and_no_title_date() {
        String json = """
                {"success": true, "postTitle": "제목", "postDate": "2024.01.15", "postUrl": "https://fanding.kr/post/1",
                 "images": [{"base64": "QQ=="}, {"base64": "QQ=="}, {"base64": "QQ=="}]}
                """;
        mockServer.expect(requestTo(SCRAPER_URL))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.scrape())
                .isInstanceOf(ScraperException.class)
                .hasMessageContaining("날짜 확인 불가");
    }
}
