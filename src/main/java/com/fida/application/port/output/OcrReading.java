package com.fida.application.port.output;

import com.fida.domain.model.ParsedOrder;

import java.util.List;

// OCR 판독 결과 — 채택한 주문과, 사람이 확인해야 할 판독 의심 경고(알림은 application이 보낸다)
public record OcrReading(
        ParsedOrder order,
        List<String> warnings // 비어 있으면 알릴 것 없음
) {
    public OcrReading {
        warnings = List.copyOf(warnings);
    }
}
