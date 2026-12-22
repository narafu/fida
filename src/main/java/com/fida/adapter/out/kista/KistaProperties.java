package com.fida.adapter.out.kista;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

// 빈 값이면 기동 실패 — .env 개행 누락으로 값이 앞 변수에 붙어도 07:00이 아니라 배포에서 드러난다
@Validated
@ConfigurationProperties(prefix = "kista")
record KistaProperties(
        @NotBlank String url, // KISTA 주소 (운영은 kista-infra Caddy 내부 리스너)
        @NotBlank String internalToken // X-Internal-Token 헤더 값
) {
    // 로그에 섞여도 토큰이 드러나지 않게 가린다
    @Override
    public String toString() {
        return "KistaProperties[url=" + url + ", internalToken=***]";
    }
}
