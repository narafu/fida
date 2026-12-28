package com.fida.application.port.output;

public interface OcrPort {
    // 매매표 이미지 1장을 판독한다 — 판독 자체가 실패하면 OcrException
    OcrReading analyze(byte[] image);
}
