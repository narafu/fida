package com.fida.adapter.out.scraper;

import com.fida.domain.exception.ScraperException;

import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;

// playwright-server 응답과 그 검증
record ScrapeResponse(boolean success, String postTitle, String postDate,
                      String postUrl, List<ImageData> images,
                      String code, // 실패 원인 코드 — 분류하지 않은 실패나 이전 사이드카면 null
                      String error) {

    // 게시글 본문 이미지 중 매매표 위치 (0-based, 3번째)
    private static final int TRADE_TABLE_IMAGE_INDEX = 2;

    void requireSuccess() {
        if (!success) {
            throw new ScraperException(SidecarFailure.withSummary(code, error, "스크래핑 실패", error));
        }
    }

    // 받은 이미지 수와 크기, 매매표로 고르는 순번 — 매매표가 다른 순번으로 옮겨 간 날을 로그로 알아볼 수 있게 한다
    String imageSummary() {
        int count = images == null ? 0 : images.size();
        String sizes = images == null ? "" : images.stream()
                .map(image -> image == null ? "?x?" : image.size())
                .collect(Collectors.joining(", "));
        return "이미지 " + count + "개 [" + sizes + "], 매매표 " + (TRADE_TABLE_IMAGE_INDEX + 1) + "번째";
    }

    // Privacy 게시글은 3번째 이미지가 매매표 — 4번째 이후(과거 매매표 등)가 붙는 날이 있어 전체 전송 시 OCR이 값을 섞음
    byte[] tradeTableImage() {
        int count = images == null ? 0 : images.size();
        if (count <= TRADE_TABLE_IMAGE_INDEX) {
            throw new ScraperException("매매표 이미지(" + (TRADE_TABLE_IMAGE_INDEX + 1) + "번째) 없음: 이미지 " + count + "개");
        }
        return decode(images.get(TRADE_TABLE_IMAGE_INDEX));
    }

    private static byte[] decode(ImageData image) {
        if (image == null || image.base64() == null) {
            throw new ScraperException("매매표 이미지 데이터 없음");
        }
        try {
            return Base64.getDecoder().decode(image.base64());
        } catch (IllegalArgumentException e) {
            throw new ScraperException("매매표 이미지 Base64 디코딩 실패", e);
        }
    }

    record ImageData(String base64, String mimeType,
                     Integer width, Integer height) { // 크기는 로그용 — 이전 사이드카면 null

        String size() {
            return dimension(width) + "x" + dimension(height);
        }

        private static String dimension(Integer value) {
            return value == null ? "?" : value.toString();
        }
    }
}
