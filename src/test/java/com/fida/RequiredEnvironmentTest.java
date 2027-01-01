package com.fida;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 운영 application.yml을 그대로 읽어 환경변수 누락이 07:00 실패가 아니라 기동 실패로 드러나는지 확인한다
@DisplayName("필수 환경변수 테스트")
class RequiredEnvironmentTest {

    private static final Map<String, String> REQUIRED = Map.of(
            "GEMINI_API_KEY", "secret-gemini",
            "KISTA_URL", "http://kista.test",
            "INTERNAL_API_TOKEN", "secret-internal",
            "TELEGRAM_BOT_TOKEN", "secret-bot",
            "TELEGRAM_CHAT_ID", "12345");

    @Test
    @DisplayName("필수 변수가 모두 있으면 기동한다")
    void starts_when_all_required_variables_present() {
        runnerWith(REQUIRED).run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GEMINI_API_KEY", "KISTA_URL", "INTERNAL_API_TOKEN", "TELEGRAM_BOT_TOKEN", "TELEGRAM_CHAT_ID"})
    @DisplayName("필수 변수가 아예 없으면 기동하지 않는다")
    void fails_when_variable_missing(String name) {
        var variables = new LinkedHashMap<>(REQUIRED);
        variables.remove(name);

        runnerWith(variables).run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GEMINI_API_KEY", "KISTA_URL", "INTERNAL_API_TOKEN", "TELEGRAM_BOT_TOKEN", "TELEGRAM_CHAT_ID", "SCRAPER_URL"})
    @DisplayName("필수 변수가 빈 값이면 기동하지 않는다")
    void fails_when_variable_blank(String name) {
        var variables = new LinkedHashMap<>(REQUIRED);
        variables.put(name, "");

        runnerWith(variables).run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("local 프로필도 KISTA 주소를 직접 지정해야 기동하고, 스케줄러는 꺼져 있다")
    void local_profile_is_safe_by_default() {
        var variables = new LinkedHashMap<>(REQUIRED);
        variables.put("spring.profiles.active", "local");
        variables.put("FIDA_SCHEDULER_ENABLED", "true"); // .env 예시를 그대로 복사한 경우

        runnerWith(variables).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getEnvironment().getProperty("fida.scheduler.enabled")).isEqualTo("false");
            assertThat(context.getEnvironment().getProperty("fanding.scraper.url")).isEqualTo("http://localhost:3000/scrape");
        });
        variables.remove("KISTA_URL");
        runnerWith(variables).run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("설정 객체의 toString()에 비밀값이 드러나지 않는다")
    void to_string_masks_secrets() {
        var variables = new LinkedHashMap<>(REQUIRED);
        variables.put("HEARTBEAT_URL", "https://hc-ping.com/secret-uuid"); // 주소를 알면 누구나 핑을 보낼 수 있다
        variables.put("ALERT_WEBHOOK_URL", "https://discord.com/api/webhooks/1/secret-token"); // 주소를 알면 누구나 글을 올릴 수 있다

        runnerWith(variables).run(context -> assertThat(context.getBeansWithAnnotation(ConfigurationProperties.class).values())
                .filteredOn(bean -> bean.getClass().getPackageName().startsWith("com.fida"))
                .hasSizeGreaterThanOrEqualTo(6)
                .allSatisfy(bean -> assertThat(bean.toString()).doesNotContain("secret-")));
    }

    private static ApplicationContextRunner runnerWith(Map<String, String> variables) {
        return new ApplicationContextRunner()
                .withUserConfiguration(ScanConfig.class)
                // 셸에 export된 변수가 "없음" 사례를 채우지 않게 한다
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(variables.entrySet().stream()
                        .map(variable -> variable.getKey() + "=" + variable.getValue())
                        .toArray(String[]::new));
    }

    @Configuration
    @EnableConfigurationProperties
    @ConfigurationPropertiesScan("com.fida.adapter")
    static class ScanConfig {
    }
}
