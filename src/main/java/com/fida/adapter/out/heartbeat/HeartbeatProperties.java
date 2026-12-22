package com.fida.adapter.out.heartbeat;

import org.springframework.boot.context.properties.ConfigurationProperties;

// 선택 기능이라 필수값으로 검증하지 않는다 — 비어 있으면 핑을 보내지 않는다
@ConfigurationProperties(prefix = "heartbeat")
record HeartbeatProperties(
        String url // healthchecks.io 핑 주소
) {
    boolean isConfigured() {
        return url != null && !url.isBlank();
    }

    // 주소를 알면 누구나 핑을 보낼 수 있어 비밀값처럼 가린다
    @Override
    public String toString() {
        return "HeartbeatProperties[url=" + (isConfigured() ? "***" : "") + "]";
    }
}
