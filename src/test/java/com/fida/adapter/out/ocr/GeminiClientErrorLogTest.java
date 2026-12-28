package com.fida.adapter.out.ocr;

import com.fida.domain.exception.OcrException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;

// 로그 출력을 캡처하므로 다른 테스트와 겹쳐 돌지 않게 한다 — 겹치면 다른 테스트의 로그가 섞이거나 빠진다
@Isolated
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("GeminiClient 오류 응답 로그 테스트")
class GeminiClientErrorLogTest {

    private static final String FAKE_KEY = "AIzaFakeKeyForLogMaskingTest0123456789";
    private static final String GEMINI_ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent";

    @ParameterizedTest
    @ValueSource(ints = {503, 501, 599}) // 재시도 대상, 즉시 실패, 표준이 아닌 상태 코드
    @DisplayName("5xx·표준이 아닌 상태 코드의 WARN 로그에는 상태 코드와 가린 본문만 남는다")
    void server_error_log_has_status_and_masked_body(int status, CapturedOutput output) {
        var builder = RestClient.builder();
        var mockServer = MockRestServiceServer.bindTo(builder).build();
        var client = new GeminiClient(builder.build(), new GeminiProperties(FAKE_KEY, Duration.ZERO));
        mockServer.expect(requestTo(GEMINI_ENDPOINT))
                .andRespond(withRawStatus(status).body("backend error for key " + FAKE_KEY + ", api_key: other-secret-value"));

        assertThatThrownBy(() -> client.generate(new byte[]{1})).isInstanceOf(OcrException.class);

        assertThat(output).contains("Gemini API 오류 응답 " + status + ": backend error for key ***, api_key: ***")
                .doesNotContain(FAKE_KEY.substring(0, 10))
                .doesNotContain("other-secret");
    }
}
