package com.fida.adapter.in.web;

import com.fida.application.port.input.ProcessTradingRecordUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "FIDA 주문", description = "매매 기록 처리 트리거")
@RestController
@RequestMapping("/api/fida")
@RequiredArgsConstructor
public class FidaOrderController {

    private final ProcessTradingRecordUseCase useCase;

    // 스크래핑 → OCR → 텔레그램 알림 → KISTA 주문 전송 파이프라인 트리거
    @Operation(
            summary = "매매 실행 트리거 [로컬/Docker Compose 전용]",
            description = """
                    스크래핑 → OCR → 텔레그램 알림 → KISTA 주문 전송 파이프라인 실행.

                    ⚠️ 로컬/Docker Compose 환경 전용: fanding.kr SPA 로그인·스크래핑을 위해 \
                    playwright-server 사이드카가 반드시 실행 중이어야 합니다. \
                    playwright-server가 없는 환경에서 호출 시 503 오류가 발생합니다."""
    )
    @ApiResponse(responseCode = "204", description = "파이프라인 처리 완료 (응답 바디 없음)")
    @ApiResponse(responseCode = "409", description = "다른 실행이 진행 중이라 거절")
    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void trigger() {
        useCase.runManually();
    }
}
