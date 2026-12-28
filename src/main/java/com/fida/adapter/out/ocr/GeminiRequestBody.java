package com.fida.adapter.out.ocr;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Gemini generateContent 요청 본문 — 운영(GeminiClient)과 재생 비교 도구(OcrReplayRunner)가 같은 조립을 써서 비교 결과가 운영 요청과 어긋나지 않게 한다
final class GeminiRequestBody {

    private GeminiRequestBody() {}

    // 이미지는 스크래퍼가 원본을 PNG로 바꿔 보낸다 (playwright-server/post-images.js toPng). responseJsonSchema가 null이면 넣지 않는다(운영은 스키마 없음)
    static Map<String, Object> of(String prompt, List<byte[]> images, Object responseJsonSchema) {
        List<Object> parts = new ArrayList<>();
        parts.add(Map.of("text", prompt));
        for (byte[] image : images) {
            parts.add(Map.of("inline_data", Map.of(
                    "mime_type", "image/png",
                    "data", Base64.getEncoder().encodeToString(image))));
        }
        // temperature 0: 동일 이미지 재요청 시 결과가 달라지는 비결정적 응답 방지
        // responseMimeType JSON: 코드펜스·따옴표 없는 콤마 숫자(14,299.87) 등 문법 오류 JSON 응답 차단
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("temperature", 0);
        config.put("responseMimeType", "application/json");
        if (responseJsonSchema != null) {
            config.put("responseJsonSchema", responseJsonSchema);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("contents", List.of(Map.of("parts", parts)));
        body.put("generationConfig", config);
        return body;
    }
}
