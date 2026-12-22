package com.fida.adapter.out.ocr;

import org.springframework.boot.context.properties.ConfigurationProperties;

// 보관은 실패해도 무해한 부가 기능이라 필수값으로 검증하지 않는다
@ConfigurationProperties(prefix = "ocr")
record OcrArchiveProperties(
        String archivePath // 보관 루트 (<root>/<yyyy-MM-dd>/<HHmmss>/)
) {
}
