package com.fida.adapter.out.notify;

import com.fida.application.port.output.OperationsAlertPort;
import com.fida.application.port.output.TradeReportPort;
import com.fida.domain.exception.NotifyException;
import com.fida.domain.model.TradingRecord;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

// 알림별 실패 처리 — 매매 알림만 실패를 전파하고 나머지는 best-effort.
// 텔레그램과 예비 웹훅(설정했을 때)에 함께 보내고, 한 곳이라도 받으면 보낸 것으로 본다(텔레그램 계정 잠김 2027-01-01)
@Slf4j
@Component
@RequiredArgsConstructor
class TelegramAdapter implements TradeReportPort, OperationsAlertPort {

    private final TelegramClient telegramClient;
    private final WebhookClient webhookClient; // 예비 채널 — URL이 없으면 쓰지 않는다

    @Override
    public void notify(TradingRecord record) {
        deliver(TelegramMessages.tradingRecord(record));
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
    public void notifyOcrWarnings(List<String> warnings) {
        sendQuietly(TelegramMessages.ocrWarnings(warnings));
    }

    // 부가 알림의 실패는 (마스킹된) 경고 로그만 남기고 삼킴
    private void sendQuietly(String message) {
        try {
            deliver(message);
        } catch (NotifyException e) {
            log.warn("{}", e.getMessage());
        }
    }

    // 두 채널에 모두 시도한다 — 둘 다 실패하면(웹훅이 없으면 텔레그램이 실패하면) 두 원인을 한 메시지에 담아 던진다
    private void deliver(String message) {
        NotifyException telegramFailure = null;
        try {
            telegramClient.send(message);
        } catch (NotifyException e) {
            telegramFailure = e;
        }
        if (!webhookClient.enabled()) {
            if (telegramFailure != null) throw telegramFailure;
            return;
        }
        try {
            webhookClient.send(message);
        } catch (NotifyException e) {
            // 실패 알림·경고 로그가 메시지만 쓰므로 웹훅 원인도 메시지에 넣는다
            if (telegramFailure != null) throw new NotifyException(telegramFailure.getMessage() + " / " + e.getMessage(), null);
            log.warn("{}", e.getMessage()); // 텔레그램이 받았으니 실패로 올리지 않는다
            return;
        }
        if (telegramFailure != null) log.warn("{} — 예비 웹훅으로 보냈다", telegramFailure.getMessage());
    }
}
