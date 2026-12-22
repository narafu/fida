package com.fida.adapter.out.ocr;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("OCR 설정 바인딩 테스트")
class OcrPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class)
            .withPropertyValues("gemini.api-key=secret-key", "ocr.archive-path=/state/ocr-archive");

    @Test
    @DisplayName("키를 읽고 재시도 간격은 60초가 기본이다")
    void binds_values() {
        runner.run(context -> {
            var gemini = context.getBean(GeminiProperties.class);
            assertThat(gemini.apiKey()).isEqualTo("secret-key");
            assertThat(gemini.retryDelay()).isEqualTo(Duration.ofSeconds(60));
            assertThat(context.getBean(OcrArchiveProperties.class).archivePath()).isEqualTo("/state/ocr-archive");
        });
    }

    @Test
    @DisplayName("Gemini 키가 빈 값이면 기동하지 않는다")
    void blank_api_key_fails_startup() {
        runner.withPropertyValues("gemini.api-key=").run(context -> assertThat(context).hasFailed()
                .getFailure().rootCause().hasMessageContaining("apiKey"));
    }

    @Test
    @DisplayName("GEMINI_API_KEY 변수가 아예 없어도 기동하지 않는다 — 운영 application.yml 기준")
    void missing_api_key_variable_fails_startup() {
        // 자리표시자를 풀지 못하면 "${GEMINI_API_KEY}" 글자가 그대로 키가 되어 검증을 통과해 버린다
        new ApplicationContextRunner()
                .withUserConfiguration(TestConfig.class)
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("apiKey"));
    }

    @Test
    @DisplayName("보관 경로는 필수값이 아니라 비어 있어도 기동한다")
    void blank_archive_path_is_allowed() {
        runner.withPropertyValues("ocr.archive-path=").run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    @DisplayName("toString()에 키가 드러나지 않는다")
    void to_string_masks_api_key() {
        assertThat(new GeminiProperties("secret-key", Duration.ZERO).toString()).doesNotContain("secret-key");
    }

    @Configuration
    @EnableConfigurationProperties({GeminiProperties.class, OcrArchiveProperties.class})
    static class TestConfig {
    }
}
