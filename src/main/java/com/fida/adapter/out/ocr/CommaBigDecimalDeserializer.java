package com.fida.adapter.out.ocr;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

import java.math.BigDecimal;

// Gemini 응답의 "1,234.5" 같은 숫자 문자열을 BigDecimal로 — GeminiResponseParser 전용이라 OCR 어댑터 패키지에 둔다
class CommaBigDecimalDeserializer extends ValueDeserializer<BigDecimal> {
    @Override
    public BigDecimal deserialize(JsonParser p, DeserializationContext ctxt) {
        String value = p.getString();
        if (value == null || value.isBlank()) {
            return null;
        }
        // "7/10" 같은 날짜·분수는 금액이 아니다 — 구분자만 지우면 710이 된다 (운영 사례 2026-08-14)
        if (value.contains("/")) {
            return null;
        }
        // 쉼표·한글 등 숫자가 아닌 문자 제거 (소수점·음수부호 유지)
        String cleaned = value.replaceAll("[^\\d.\\-]", "");
        if (cleaned.isEmpty() || cleaned.equals("-") || cleaned.equals(".")) {
            return null;
        }
        try {
            return new BigDecimal(cleaned);
        } catch (NumberFormatException e) {
            // 날짜 문자열("2026-01-06") 등 숫자로 변환 불가한 경우 null 처리
            return null;
        }
    }
}
