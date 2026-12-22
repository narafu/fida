package com.fida.adapter.out.heartbeat;

import com.fida.application.port.output.HeartbeatPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Slf4j
@Component
@RequiredArgsConstructor
class HeartbeatAdapter implements HeartbeatPort {

    private final RestClient restClient; // 공용 빈(RestClientConfig) 재사용 — 빈 이름/필드명 일치 필수
    private final HeartbeatProperties properties;

    @Override
    public void ping() {
        // url 미설정 시 핑 생략 — dead-man's switch를 쓰지 않는 환경(로컬 등)에서 무해하게 동작
        if (!properties.isConfigured()) return;
        try {
            restClient.get().uri(properties.url()).retrieve().toBodilessEntity();
            log.info("heartbeat 핑 완료");
        } catch (Exception e) {
            // 핑 실패는 매매 흐름에 영향 없어야 함 — 로그만 남기고 삼킴
            // 오류 메시지에 핑 주소가 들어 있어 원인 종류만 남긴다
            log.warn("heartbeat 핑 실패: {}", NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
        }
    }
}
