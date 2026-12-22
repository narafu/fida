package com.fida.adapter.out.notify;

import com.fida.domain.exception.NotifyException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

// 텔레그램 메시지 전송 1회와 오류 변환만 맡는다
@Component
@RequiredArgsConstructor
class TelegramClient {

    private final RestClient restClient; // 공용 빈 (RestClientConfig)
    private final TelegramProperties properties;

    void send(String message) {
        String url = "https://api.telegram.org/bot" + properties.botToken() + "/sendMessage";
        Map<String, String> body = Map.of("chat_id", properties.chatId(), "text", message);
        try {
            restClient.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            // 요청 URL에 봇 토큰이 포함됨 — 메시지 마스킹 + 원인 체인 제거로 로그·응답 유출 차단
            String reason = String.valueOf(e.getMessage()).replace(properties.botToken(), "***");
            throw new NotifyException("텔레그램 알림 실패: " + e.getClass().getSimpleName() + " " + reason, null);
        }
    }
}
