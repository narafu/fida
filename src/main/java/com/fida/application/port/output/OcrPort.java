package com.fida.application.port.output;

import com.fida.domain.model.ParsedOrder;

import java.util.List;

public interface OcrPort {
    ParsedOrder analyze(List<byte[]> images);
}
