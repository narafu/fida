package com.fida.adapter.out.ocr;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fida.domain.exception.OcrException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

// Gemini generateContent 1회 호출 — 재시도 판단은 호출자(GeminiVisionAdapter) 몫
@Slf4j
@Component
@RequiredArgsConstructor
class GeminiClient {

    // 2026-12-13 재생 비교(findings/06)에서 현행 프롬프트로 21건을 모두 맞힌 모델. flash-lite는 20건
    private static final String ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent";

    // 바꾸려면 보관 이미지 재생 비교(OcrReplayRunner)를 먼저 돌린다 — 테스트가 내용을 해시로 고정한다
    static final String PROMPT = loadPrompt("/ocr/gemini-prompt.txt");

    private final RestClient restClient; // Gemini HTTP 호출 (공용 빈 RestClientConfig)
    @Value("${gemini.api-key}")
    private String apiKey; // Gemini API 키

    // 응답 텍스트 반환. 503은 HttpServerErrorException 그대로 전파(재시도 대상), 그 외 오류는 OcrException — 실패 알림은 TradingRunService가 보낸다
    String generate(byte[] image) {
        // Gemini 400 "Unable to process input image" 진단용 — 실제 전송 바이트 크기·헤더 확인
        logImageDiagnostics(image);
        GeminiResponse response;
        try {
            // API 키는 헤더로 전송 — URL 쿼리에 두면 RestClientException 메시지에 포함돼 로그·텔레그램으로 유출됨
            response = restClient.post()
                    .uri(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("x-goog-api-key", apiKey)
                    .body(buildRequest(image))
                    .retrieve()
                    .body(GeminiResponse.class);
        } catch (HttpClientErrorException.TooManyRequests e) {
            // 유료 키의 분당 한도·지출 한도 초과나 선불 잔액 소진 — 네트워크 장애가 아니므로 원인을 명확히 노출
            log.warn("Gemini API 한도 초과 (429): {}", e.getResponseBodyAsString());
            throw new OcrException("Gemini API 한도 초과 (429)", e);
        } catch (HttpServerErrorException e) {
            if (e.getStatusCode() == HttpStatus.SERVICE_UNAVAILABLE) {
                throw e;
            }
            // 503 외 서버 오류: 재시도 없이 즉시 실패
            log.error("Gemini API 오류 ({})", e.getStatusCode(), e);
            throw new OcrException("Gemini API 오류: " + e.getStatusCode(), e);
        } catch (RestClientException e) {
            // 네트워크 등 통신 오류: 즉시 실패. 최상위 알림에 원인이 보이도록 메시지에 포함 (API 키는 헤더라 노출 없음)
            log.error("Gemini API 통신 오류", e);
            throw new OcrException("Gemini API 통신 오류: " + e.getMessage(), e);
        }

        String text = extractText(response);
        if (text == null || text.isBlank()) {
            throw new OcrException("Gemini 응답 텍스트 없음");
        }
        return text;
    }

    // 파일 끝 개행은 프롬프트에 넣지 않는다
    private static String loadPrompt(String path) {
        try (InputStream in = GeminiClient.class.getResourceAsStream(path)) {
            return new String(Objects.requireNonNull(in, path).readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException("프롬프트를 읽지 못했습니다: " + path, e);
        }
    }

    private Object buildRequest(byte[] image) {
        var parts = List.of(
                Map.of("text", PROMPT),
                Map.of("inline_data", Map.of(
                        // 스크래퍼가 게시글 원본 이미지를 PNG로 변환해 보낸다 (playwright-server/post-images.js toPng)
                        "mime_type", "image/png",
                        "data", Base64.getEncoder().encodeToString(image)
                )));
        // temperature 0: 동일 이미지 재요청 시 결과가 달라지는 비결정적 응답 방지
        // responseMimeType JSON: 코드펜스·따옴표 없는 콤마 숫자(14,299.87) 등 문법 오류 JSON 응답 차단
        return Map.of(
                "contents", List.of(Map.of("parts", parts)),
                "generationConfig", Map.of("temperature", 0, "responseMimeType", "application/json")
        );
    }

    private void logImageDiagnostics(byte[] image) {
        // 형식 판별에 필요한 앞 12바이트만 남긴다
        String header = HexFormat.ofDelimiter(" ").withUpperCase().formatHex(image, 0, Math.min(image.length, 12));
        log.info("Gemini 이미지 진단 bytes={} header={}", image.length, header);
    }

    private String extractText(GeminiResponse response) {
        if (response == null || response.candidates() == null || response.candidates().isEmpty()) {
            return null;
        }
        var candidate = response.candidates().get(0);
        if (candidate.content() == null || candidate.content().parts() == null || candidate.content().parts().isEmpty()) {
            return null;
        }
        // 생각(thought) 파트는 빼고 나머지 텍스트를 잇는다 — 생각 모델은 응답 텍스트를 여러 파트로 나눌 수 있다
        StringBuilder text = new StringBuilder();
        for (Part part : candidate.content().parts()) {
            if (!Boolean.TRUE.equals(part.thought()) && part.text() != null) {
                text.append(part.text());
            }
        }
        return text.toString();
    }

    // ── Gemini API 응답 DTO ─────────────────────────────────────────
    @JsonIgnoreProperties(ignoreUnknown = true)
    record GeminiResponse(List<Candidate> candidates) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Candidate(Content content) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Content(List<Part> parts) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Part(String text, Boolean thought) {}
}
