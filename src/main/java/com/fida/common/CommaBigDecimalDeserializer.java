package com.fida.common;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

import java.math.BigDecimal;

public class CommaBigDecimalDeserializer extends ValueDeserializer<BigDecimal> {
    @Override
    public BigDecimal deserialize(JsonParser p, DeserializationContext ctxt) {
        String value = p.getString();
        if (value == null || value.isBlank()) {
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