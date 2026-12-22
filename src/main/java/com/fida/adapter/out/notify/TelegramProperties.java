package com.fida.adapter.out.notify;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

// 빈 값이면 기동 실패 — 알림이 빠지면 다른 실패도 알 수 없다
@Validated
@ConfigurationProperties(prefix = "telegram")
record TelegramProperties(
        @NotBlank String botToken,
        @NotBlank String chatId // 알림을 받을 채팅
) {
    // 로그에 섞여도 토큰이 드러나지 않게 가린다
    @Override
    public String toString() {
        return "TelegramProperties[botToken=***, chatId=" + chatId + "]";
    }
}
