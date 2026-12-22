package com.fida.adapter.out.notify;

import com.fida.application.port.output.NotifyPort;
import com.fida.domain.exception.NotifyException;
import com.fida.domain.model.TradingRecord;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

// 알림별 실패 처리 — 매매 알림만 실패를 전파하고 나머지는 best-effort
@Slf4j
@Component
@RequiredArgsConstructor
class TelegramAdapter implements NotifyPort {

    private final TelegramClient telegramClient;

    @Override
    public void notify(TradingRecord record) {
        telegramClient.send(TelegramMessages.tradingRecord(record));
    }

    @Override
    public void notifyKistaSuccess(TradingRecord record, UUID savedId) {
        sendQuietly(TelegramMessages.kistaSaved(record, savedId));
    }

    @Override
    public void notifyKistaAlreadyStored(TradingRecord record) {
        sendQuietly(TelegramMessages.kistaAlreadyStored(record));
    }

    @Override
    public void notifyApplicationFailure(String stage, Throwable cause) {
        sendQuietly(TelegramMessages.applicationFailure(stage, cause));
    }

    @Override
    public void notifyOcrWarning(String warning) {
        sendQuietly(TelegramMessages.ocrWarning(warning));
    }

    // 부가 알림의 실패는 (마스킹된) 경고 로그만 남기고 삼킴
    private void sendQuietly(String message) {
        try {
            telegramClient.send(message);
        } catch (NotifyException e) {
            log.warn("{}", e.getMessage());
        }
    }
}
