package com.fida.application.service;

import com.fida.domain.model.TradingRecord;

import java.time.LocalDate;
import java.util.Set;

// 마지막 실행의 결과 — 07:20 재시도가 무엇을 다시 돌릴지 정하는 근거
sealed interface RunState {

    // OCR 검증을 통과하지 못했거나 아직 실행한 적이 없음 → 재시도는 전체 실행
    record Incomplete() implements RunState {
    }

    // 모든 단계 성공 → 같은 날 재시도는 건너뛴다
    record Succeeded(LocalDate runDate) implements RunState {
    }

    // OCR 검증 뒤 일부 단계만 실패 → 같은 날 재시도는 같은 기록으로 그 단계만 다시 실행한다
    record PartiallyFailed(LocalDate runDate, TradingRecord record, Set<PipelineStep> failedSteps) implements RunState {
    }
}
