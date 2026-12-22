package com.fida.adapter.out.scraper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SidecarFailure 테스트")
class SidecarFailureTest {

    private static final String FALLBACK = "Fanding 스크래퍼 실패";

    @ParameterizedTest
    @CsvSource({
            "BROWSER_LAUNCH_FAILED, 브라우저 실행 실패 (Chromium/Puppeteer)",
            "LOGIN_FAILED, Fanding 로그인 실패",
            "POST_IMAGE_NOT_FOUND, Fanding 게시글 이미지 없음"
    })
    @DisplayName("원인 코드가 있으면 문구와 무관하게 코드로 요약을 고른다")
    void withSummary_prefers_code(String code, String summary) {
        assertThat(SidecarFailure.withSummary(code, "Failed to launch the browser process", FALLBACK, "상세"))
                .isEqualTo(summary + ": 상세");
    }

    @Test
    @DisplayName("코드가 없거나 모르는 코드면 오류 문구로 고른다 — 브라우저 기동 실패가 가장 먼저")
    void withSummary_falls_back_to_text() {
        assertThat(SidecarFailure.withSummary(null, "Failed to launch the browser process! 로그인 실패", FALLBACK, "상세"))
                .isEqualTo("브라우저 실행 실패 (Chromium/Puppeteer): 상세");
        assertThat(SidecarFailure.withSummary(null, "로그인 실패: 자격증명을 확인하세요.", FALLBACK, "상세"))
                .isEqualTo("Fanding 로그인 실패: 상세");
        assertThat(SidecarFailure.withSummary("NEW_CODE", "게시글 본문에서 이미지를 찾을 수 없습니다.", FALLBACK, "상세"))
                .isEqualTo("Fanding 게시글 이미지 없음: 상세");
        assertThat(SidecarFailure.withSummary(null, "timeout", FALLBACK, "상세")).isEqualTo("Fanding 스크래퍼 실패: 상세");
        assertThat(SidecarFailure.withSummary(null, null, FALLBACK, "상세")).isEqualTo("Fanding 스크래퍼 실패: 상세");
    }
}
