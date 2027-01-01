package com.fida.adapter.out.notify;

import com.fida.domain.exception.NotifyException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

// 예비 웹훅 전송 1회와 오류 변환만 맡는다 — 텔레그램이 막혀도 알림을 받을 곳
@Component
@RequiredArgsConstructor
class WebhookClient {

    // Discord 본문 한도(2,000자) 안쪽
    private static final int MAX_CONTENT_LENGTH = 1_900;

    private final RestClient restClient; // 공용 빈 (RestClientConfig)
    private final WebhookProperties properties;

    boolean enabled() {
        return properties.enabled();
    }

    void send(String message) {
        // allowed_mentions를 비워 본문의 멘션이 사람을 부르지 않게 한다
        Map<String, Object> body = Map.of(
                "content", truncate(message),
                "allowed_mentions", Map.of("parse", List.of()));
        try {
            restClient.post()
                    .uri(properties.url())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            // 웹훅 주소가 곧 비밀 — 메시지에서 가리고 원인 체인을 끊는다
            String reason = String.valueOf(e.getMessage()).replace(properties.url(), "***");
            throw new NotifyException("웹훅 알림 실패: " + e.getClass().getSimpleName() + " " + reason, null);
        }
    }

    // 글자(코드 포인트) 단위로 자른다 — 이모지 한가운데를 자르면 깨진 문자가 남는다
    private static String truncate(String message) {
        if (message.codePointCount(0, message.length()) <= MAX_CONTENT_LENGTH) return message;
        return message.substring(0, message.offsetByCodePoints(0, MAX_CONTENT_LENGTH)) + "…";
    }
}
