package com.fida.adapter.out.notify;

import com.fida.domain.exception.NotifyException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("WebhookClient 테스트")
class WebhookClientTest {

    // 연결이 거절되는 주소 — Spring 오류 메시지가 주소를 바꿔 담는 경우(쿼리 제거, 공백·따옴표)를 모두 본다
    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:1/api/webhooks/1/SECRET",
            "http://127.0.0.1:1/api/webhooks/1/SECRET?wait=true",
            "http://127.0.0.1:1/api/webhooks/1/SECRET?thread_id=5",
            "http://127.0.0.1:1/api/webhooks/1/SECRET ",
            "\"http://127.0.0.1:1/api/webhooks/1/SECRET\""})
    @DisplayName("연결에 실패해도 오류 메시지에 웹훅 주소를 남기지 않는다")
    void failure_message_never_contains_url(String url) {
        var client = new WebhookClient(RestClient.create(), new WebhookProperties(url));

        assertThatThrownBy(() -> client.send("x"))
                .isInstanceOf(NotifyException.class)
                .hasMessageStartingWith("웹훅 알림 실패: ")
                .hasMessageNotContaining("SECRET")
                .hasNoCause();
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(BindConfig.class)
                // 셸에 export된 변수가 결과를 바꾸지 않게 한다
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
                .withInitializer(new ConfigDataApplicationContextInitializer());
    }

    @Test
    @DisplayName("ALERT_WEBHOOK_URL이 application.yml을 거쳐 WebhookProperties에 들어간다 — 키 오타로 조용히 꺼지지 않게")
    void binds_alert_webhook_url() {
        runner()
                .withPropertyValues("ALERT_WEBHOOK_URL=https://discord.test/api/webhooks/1/token")
                .run(context -> {
                    var properties = context.getBean(WebhookProperties.class);
                    assertThat(properties.url()).isEqualTo("https://discord.test/api/webhooks/1/token");
                    assertThat(properties.enabled()).isTrue();
                });
    }

    @Test
    @DisplayName("ALERT_WEBHOOK_URL이 없으면 웹훅은 꺼진다")
    void disabled_without_url() {
        runner()
                .run(context -> assertThat(context.getBean(WebhookProperties.class).enabled()).isFalse());
    }

    @Configuration
    @EnableConfigurationProperties(WebhookProperties.class)
    static class BindConfig {
    }
}
