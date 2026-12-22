package com.fida.adapter.out.scraper;

// 사이드카 실패 → 실패 알림용 요약
final class SidecarFailure {

    private static final String BROWSER_LAUNCH_FAILED = "브라우저 실행 실패 (Chromium/Puppeteer)";
    private static final String LOGIN_FAILED = "Fanding 로그인 실패";
    private static final String POST_IMAGE_NOT_FOUND = "Fanding 게시글 이미지 없음";

    private SidecarFailure() {
    }

    // 실패 알림이 짧은 사유를 보여 주도록 원인 요약을 골라 메시지 맨 앞에 붙인다 — "{요약}: {상세}"
    static String withSummary(String code, String sidecarError, String fallbackSummary, String detail) {
        return summarize(code, sidecarError, fallbackSummary) + ": " + detail;
    }

    // 코드는 playwright-server/scrape-error.js가 정한다
    private static String summarize(String code, String sidecarError, String fallbackSummary) {
        return switch (code) {
            case "BROWSER_LAUNCH_FAILED" -> BROWSER_LAUNCH_FAILED;
            case "LOGIN_FAILED" -> LOGIN_FAILED;
            case "POST_IMAGE_NOT_FOUND" -> POST_IMAGE_NOT_FOUND;
            case null, default -> summarizeByText(sidecarError, fallbackSummary);
        };
    }

    // 코드를 보내지 않는 이전 사이드카용 — 코드가 있는 사이드카가 운영에 올라간 뒤 다음 배포에서 지운다
    // 판별 순서: 브라우저 기동 → 로그인 → 이미지
    private static String summarizeByText(String sidecarError, String fallbackSummary) {
        if (sidecarError == null) return fallbackSummary;
        if (sidecarError.contains("Failed to launch the browser process")) return BROWSER_LAUNCH_FAILED;
        if (sidecarError.contains("로그인 실패")) return LOGIN_FAILED;
        if (sidecarError.contains("이미지를 찾을 수 없습니다")) return POST_IMAGE_NOT_FOUND;
        return fallbackSummary;
    }
}
