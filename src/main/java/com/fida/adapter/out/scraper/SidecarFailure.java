package com.fida.adapter.out.scraper;

// 사이드카 오류 문구 → 실패 알림용 요약
final class SidecarFailure {

    private SidecarFailure() {
    }

    // 실패 알림이 짧은 사유를 보여 주도록 사이드카 오류 문구로 요약을 골라 메시지 맨 앞에 붙인다 — "{요약}: {상세}"
    // 문구는 playwright-server(scrape-fanding.js·Puppeteer)가 정하므로 여기 한곳에서만 해석한다. 판별 순서: 브라우저 기동 → 로그인 → 이미지
    static String withSummary(String sidecarError, String fallbackSummary, String detail) {
        return summarize(sidecarError, fallbackSummary) + ": " + detail;
    }

    private static String summarize(String sidecarError, String fallbackSummary) {
        if (sidecarError == null) return fallbackSummary;
        if (sidecarError.contains("Failed to launch the browser process")) return "브라우저 실행 실패 (Chromium/Puppeteer)";
        if (sidecarError.contains("로그인 실패")) return "Fanding 로그인 실패";
        if (sidecarError.contains("이미지를 찾을 수 없습니다")) return "Fanding 게시글 이미지 없음";
        return fallbackSummary;
    }
}
