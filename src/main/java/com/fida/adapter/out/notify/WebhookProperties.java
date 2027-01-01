package com.fida.adapter.out.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;

// 예비 알림 웹훅(Discord 형식) — 비어 있으면 텔레그램만 보낸다. 텔레그램 계정이 잠긴 2027-01-01에 추가
@ConfigurationProperties(prefix = "alert-webhook")
record WebhookProperties(
        String url // 웹훅 URL — 주소 자체가 비밀이라 로그에 남기지 않는다
) {
    boolean enabled() {
        return url != null && !url.isBlank();
    }

    // 로그에 섞여도 웹훅 주소가 드러나지 않게 가린다
    @Override
    public String toString() {
        return "WebhookProperties[url=" + (enabled() ? "***" : "") + "]";
    }
}
