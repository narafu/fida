package com.fida.application.port.output;

import java.util.UUID;

// KISTA 전송 결과 — 409(같은 날짜에 다른 내용이 이미 저장됨)는 실패가 아닌 결과로 표현해 재시도 루프를 끊는다
public sealed interface KistaSendResult {

    // 새로 저장했거나 같은 내용이 이미 있어 200을 받은 경우
    record Saved(UUID id) implements KistaSendResult {}

    // 같은 (tradeDate, ticker)에 다른 내용이 이미 저장돼 이번 값은 반영되지 않은 경우 (HTTP 409)
    record AlreadyStored() implements KistaSendResult {}
}
