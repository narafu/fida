package com.fida.config;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
@RequiredArgsConstructor
public class RestClientConfig {

    // 모든 외부 호출 공통 연결 타임아웃
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    private final ClientHttpRequestFactoryBuilder<?> requestFactoryBuilder; // Boot 자동 구성 — spring.http.clients.imperative.factory 반영
    private final HttpClientSettings httpClientSettings; // Boot 자동 구성 — spring.http.clients.*(리다이렉트·SSL 등) 반영

    // Gemini·KISTA·텔레그램·heartbeat 공용 — 주입은 필드명 restClient로 이름 매칭
    @Bean
    public RestClient restClient(RestClient.Builder builder) {
        return withTimeouts(builder, Duration.ofSeconds(120));
    }

    // playwright 스크래핑 전용 — execFile 170s보다 길게 두어 스크래퍼 쪽 타임아웃 오류 바디를 받는다.
    // 공용 빈을 늘리면 Gemini·KISTA·텔레그램 호출까지 길어져 실행이 07:20 재시도와 겹칠 수 있어 분리
    // (주입은 필드명 scraperRestClient로 이름 매칭)
    @Bean
    public RestClient scraperRestClient(RestClient.Builder builder) {
        return withTimeouts(builder, Duration.ofSeconds(180));
    }

    // 예비 알림 웹훅 전용 — 매매 알림이 KISTA 전송보다 먼저 나가므로, 응답 없는 웹훅이 공용 120초만큼 전송을 늦추지 않게
    // 짧게 둔다(연결 10초 + 읽기 10초). 주입은 필드명 webhookRestClient로 이름 매칭
    @Bean
    public RestClient webhookRestClient(RestClient.Builder builder) {
        return withTimeouts(builder, Duration.ofSeconds(10));
    }

    // Boot 설정은 유지하고 타임아웃만 덮어쓴다. 자동 구성 Builder는 프로토타입이라 빈마다 새 인스턴스 — 다른 빈에 번지지 않는다
    private RestClient withTimeouts(RestClient.Builder builder, Duration readTimeout) {
        var settings = httpClientSettings.withTimeouts(CONNECT_TIMEOUT, readTimeout);
        return builder.requestFactory(requestFactoryBuilder.build(settings)).build();
    }
}
