package com.fida.domain.exception;

// 다른 실행이 끝나지 않아 이번 실행을 거절함 — 두 실행이 겹치면 매매 알림이 중복되고 서로의 재시도 상태를 덮어쓴다
public final class RunInProgressException extends FidaException {
    public RunInProgressException() {
        super("다른 실행이 진행 중이라 이번 실행을 거절했습니다");
    }
}
