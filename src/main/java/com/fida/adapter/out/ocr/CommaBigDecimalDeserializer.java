package com.fida.adapter.out.ocr;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

import java.math.BigDecimal;
import java.util.regex.Pattern;

// Gemini 응답의 "1,234.5" 같은 숫자 문자열을 BigDecimal로 — GeminiResponseParser 전용이라 OCR 어댑터 패키지에 둔다
class CommaBigDecimalDeserializer extends ValueDeserializer<BigDecimal> {

    // 숫자와 숫자 사이에 쉼표·소수점·공백이 아닌 문자가 낀 값 (예: "7/10", "7월 10일")
    private static final Pattern SEPARATED_NUMBERS = Pattern.compile("\\d[^\\d.,]*[^\\d.,\\s][^\\d.,]*\\d");

    @Override
    public BigDecimal deserialize(JsonParser p, DeserializationContext ctxt) {
        String value = p.getString();
        if (value == null || value.isBlank()) {
            return null;
        }
        // 날짜·분수는 금액이 아니다 — 구분자만 지우면 "7/10"이 710이 된다 (운영 사례 2026-08-14)
        if (SEPARATED_NUMBERS.matcher(value).find()) {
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
