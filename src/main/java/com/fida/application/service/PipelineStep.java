package com.fida.application.service;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// OCR 검증 뒤에 도는 단계 (선언 순서 = 실행 순서)
@Getter
@RequiredArgsConstructor
enum PipelineStep {
    TRADE_NOTIFY("매매 알림"), KISTA("KISTA 전송");

    private final String label; // 로그 표기
}
