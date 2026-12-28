package com.fida.adapter.out.scraper;

import com.fida.adapter.out.scraper.ScrapeResponse.ImageData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ScrapeResponse 테스트")
class ScrapeResponseTest {

    @Test
    @DisplayName("이미지 요약은 이미지 수·크기와 매매표로 고르는 순번을 담는다")
    void imageSummary_lists_count_sizes_and_trade_table_index() {
        var response = withImages(image(640, 480), image(610, 802), image(610, 1200));

        assertThat(response.imageSummary()).isEqualTo("이미지 3개 [640x480, 610x802, 610x1200], 매매표 3번째");
    }

    @Test
    @DisplayName("크기를 보내지 않는 사이드카나 빈 항목은 크기를 ?로 적는다")
    void imageSummary_marks_unknown_sizes() {
        var response = withImages(new ImageData("AQ==", "image/png", null, null), image(610, null), null);

        assertThat(response.imageSummary()).isEqualTo("이미지 3개 [?x?, 610x?, ?x?], 매매표 3번째");
    }

    @Test
    @DisplayName("이미지 목록이 없어도 요약을 만든다")
    void imageSummary_without_images() {
        var response = new ScrapeResponse(true, "제목", null, "url", null, null, null);

        assertThat(response.imageSummary()).isEqualTo("이미지 0개 [], 매매표 3번째");
    }

    private static ImageData image(Integer width, Integer height) {
        return new ImageData("AQ==", "image/png", width, height);
    }

    private static ScrapeResponse withImages(ImageData... images) {
        List<ImageData> list = Arrays.asList(images); // null 항목을 그대로 담는다
        return new ScrapeResponse(true, "제목", null, "url", list, null, null);
    }
}
