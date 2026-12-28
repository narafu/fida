package com.fida.adapter.out.ocr;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fida.domain.exception.OcrException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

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

    // 잠시 뒤 회복될 수 있는 서버 오류 — 60초 뒤 다시 요청한다. 그 밖의 5xx는 즉시 실패
    private static final Set<Integer> TRANSIENT_STATUSES = Set.of(500, 502, 503, 504);
    // 거부 사유로 남길 응답 본문 길이 — 텔레그램 실패 알림이 180자에서 자르므로 길게 두지 않는다
    private static final int BODY_EXCERPT_LENGTH = 200;
    // 오류 본문의 "api_key: 값" 형태 — 따옴표 유무와 상관없이 값만 가린다
    private static final Pattern API_KEY_FIELD = Pattern.compile("(?i)(api_key\"?\\s*:\\s*\"?)[^\\s\",}\\]]+");

    private final RestClient restClient; // Gemini HTTP 호출 (공용 빈 RestClientConfig)
    private final GeminiProperties properties;

    // 응답 텍스트 반환. 500·502·503·504는 GeminiUnavailableException(재시도 대상), 그 외 오류는 재시도하지 않는 OcrException — 실패 알림은 TradingRunService가 보낸다
    String generate(byte[] image) {
        // Gemini 400 "Unable to process input image" 진단용 — 실제 전송 바이트 크기·헤더 확인
        logImageDiagnostics(image);
        GeminiResponse response;
        try {
            // API 키는 헤더로 전송 — URL 쿼리에 두면 RestClientException 메시지에 포함돼 로그·텔레그램으로 유출됨
            response = restClient.post()
                    .uri(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("x-goog-api-key", properties.apiKey())
                    .body(GeminiRequestBody.of(PROMPT, List.of(image), null))
                    .retrieve()
                    .body(GeminiResponse.class);
        } catch (HttpClientErrorException.TooManyRequests e) {
            // 유료 키의 분당 한도·지출 한도 초과나 선불 잔액 소진 — 네트워크 장애가 아니므로 원인을 명확히 노출
            // 원래 예외는 cause로 붙이지 않는다 — 그 메시지에 가리지 않은 응답 본문이 들어 있어 실패 로그의 Caused by로 남는다
            log.warn("Gemini API 한도 초과 (429): {}", maskSecrets(e.getResponseBodyAsString()));
            throw new OcrException("Gemini API 한도 초과 (429)");
        } catch (HttpClientErrorException e) {
            // 요청 자체가 거부됨(키·이미지·요청 형식) — 다시 보내도 같아 재시도하지 않고, 사유를 알 수 있게 가린 본문 앞부분을 남긴다
            // 원래 예외는 cause로 붙이지 않는다 — 429와 같은 이유
            String body = excerpt(maskSecrets(e.getResponseBodyAsString()));
            throw new OcrException("Gemini 요청 거부: " + e.getStatusCode().value() + (body.isEmpty() ? "" : " " + body));
        } catch (RestClientResponseException e) {
            // 5xx와 표준이 아닌 상태 코드 — 원래 예외는 cause로 붙이지 않고(429와 같은 이유) 가린 본문 앞부분은 로그에만 남긴다
            int status = e.getStatusCode().value();
            log.warn("Gemini API 오류 응답 {}: {}", status, excerpt(maskSecrets(e.getResponseBodyAsString())));
            if (TRANSIENT_STATUSES.contains(status)) {
                throw new GeminiUnavailableException(status);
            }
            throw new OcrException("Gemini API 오류: " + status);
        } catch (RestClientException e) {
            // 네트워크 등 통신 오류: 즉시 실패. 실패 알림에 원인이 보이도록 메시지에 포함 (API 키는 헤더라 노출 없음)
            throw new OcrException("Gemini API 통신 오류: " + e.getMessage(), e);
        }

        String text = extractText(response);
        if (text == null || text.isBlank()) {
            throw new OcrException("Gemini 응답 텍스트 없음");
        }
        return text;
    }

    // 오류 본문에 키가 되돌아와도 로그·실패 알림에 남지 않게 가린다 — 자르기 전에 가려야 잘린 키 조각도 남지 않는다
    private String maskSecrets(String body) {
        if (body == null) {
            return "";
        }
        String masked = properties.apiKey().isBlank() ? body : body.replace(properties.apiKey(), "***");
        return API_KEY_FIELD.matcher(masked).replaceAll("$1***");
    }

    private static String excerpt(String body) {
        String flat = body.strip().replaceAll("\\s+", " ");
        return flat.length() <= BODY_EXCERPT_LENGTH ? flat : flat.substring(0, BODY_EXCERPT_LENGTH);
    }

    // 파일 끝 개행은 프롬프트에 넣지 않는다
    private static String loadPrompt(String path) {
        try (InputStream in = GeminiClient.class.getResourceAsStream(path)) {
            return new String(Objects.requireNonNull(in, path).readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException("프롬프트를 읽지 못했습니다: " + path, e);
        }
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
