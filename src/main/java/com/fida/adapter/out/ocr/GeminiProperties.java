package com.fida.adapter.out.ocr;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 키가 빈 값이면 기동 실패 — 07:00에 실패하는 대신 배포 헬스 게이트에서 걸려 자동 롤백된다
@Validated
@ConfigurationProperties(prefix = "gemini")
record GeminiProperties(
        @NotBlank String apiKey,
        @DefaultValue("60s") Duration retryDelay // 일시 서버 오류(500·502·503·504) 뒤 다시 요청하기까지의 대기
) {
    // 로그에 섞여도 키가 드러나지 않게 가린다
    @Override
    public String toString() {
        return "GeminiProperties[apiKey=***, retryDelay=" + retryDelay + "]";
    }
}
