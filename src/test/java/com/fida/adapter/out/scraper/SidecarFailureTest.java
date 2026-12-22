package com.fida.adapter.out.scraper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SidecarFailure 테스트")
class SidecarFailureTest {

    @Test
    @DisplayName("사이드카 오류 문구로 요약을 골라 메시지 맨 앞에 붙인다 — 브라우저 기동 실패가 가장 먼저")
    void withSummary_prefixes_summary_chosen_from_sidecar_error() {
        var fallback = "Fanding 스크래퍼 실패";
        assertThat(SidecarFailure.withSummary("Failed to launch the browser process! 로그인 실패", fallback, "상세"))
                .isEqualTo("브라우저 실행 실패 (Chromium/Puppeteer): 상세");
        assertThat(SidecarFailure.withSummary("로그인 실패: 자격증명을 확인하세요.", fallback, "상세"))
                .isEqualTo("Fanding 로그인 실패: 상세");
        assertThat(SidecarFailure.withSummary("게시글 본문에서 이미지를 찾을 수 없습니다.", fallback, "상세"))
                .isEqualTo("Fanding 게시글 이미지 없음: 상세");
        assertThat(SidecarFailure.withSummary("timeout", fallback, "상세")).isEqualTo("Fanding 스크래퍼 실패: 상세");
        assertThat(SidecarFailure.withSummary(null, fallback, "상세")).isEqualTo("Fanding 스크래퍼 실패: 상세");
    }
}
