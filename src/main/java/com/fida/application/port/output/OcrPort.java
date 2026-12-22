package com.fida.application.port.output;

import com.fida.domain.model.ParsedOrder;

public interface OcrPort {
    ParsedOrder analyze(byte[] image);
}
