package com.fida.application.service;

import com.fida.domain.exception.KistaException;
import com.fida.domain.model.KistaSendResult;
import com.fida.domain.model.ScrapedPost;
import com.fida.domain.model.TradingRecord;
import com.fida.domain.port.in.ProcessTradingRecordUseCase;
import com.fida.domain.port.out.KistaPort;
import com.fida.domain.port.out.NotifyPort;
import com.fida.domain.port.out.OcrPort;
import com.fida.domain.port.out.ScraperPort;
import com.fida.domain.port.out.SheetPort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
public class TradingRecordService implements ProcessTradingRecordUseCase {

    private final ScraperPort scraper;
    private final OcrPort ocr;
    private final SheetPort sheet;
    private final NotifyPort notify;
    private final KistaPort kista;
    private final Clock clock; // 실행일(KST) 판단 기준 — ClockConfig

    // OCR까지 끝나고 뒤 단계 일부만 실패한 마지막 실행 — 07:20 재시도가 스크래핑·OCR·성공한 단계를 반복하지 않도록 보관
    private final AtomicReference<FailedRun> lastFailedRun = new AtomicReference<>();

    // OCR 검증 뒤에 도는 단계 (선언 순서 = 실행 순서)
    private enum Step {
        SHEET("시트 기록"), TRADE_NOTIFY("매매 알림"), KISTA("KISTA 전송");

        private final String label;

        Step(String label) {
            this.label = label;
        }
    }

    private record FailedRun(LocalDate runDate, TradingRecord record, Set<Step> failedSteps) {
    }

    public TradingRecordService(ScraperPort scraper, OcrPort ocr, @Lazy SheetPort sheet,
                                NotifyPort notify, KistaPort kista, Clock clock) {
        this.scraper = scraper;
        this.ocr = ocr;
        this.sheet = sheet;
        this.notify = notify;
        this.kista = kista;
        this.clock = clock;
    }

    @Override
    public void process() {
        lastFailedRun.set(null); // 새 전체 실행은 이전 실패 상태를 버린다
        long startedAt = System.currentTimeMillis();
        var post = scraper.scrape();
        post.requireNotOlderThan(LocalDate.now(clock)); // 지난 글이면 OCR 전에 실패 → 07:20 재시도
        processPost(post);
        // 서버 로그만으로 실행 결과를 확인할 수 있도록 전체 완료·소요 시간 기록
        log.info("파이프라인 완료 ({}ms)", System.currentTimeMillis() - startedAt);
    }

    // 같은 날 실패한 단계만 다시 실행 — 시트 중복 기록·매매 알림 중복·KISTA 재전송(409)을 막는다
    // 실패 상태가 없거나(스크래핑·OCR·검증 단계 실패) 다른 날 것이면 전체를 다시 실행한다
    @Override
    public void retryFailedSteps() {
        var failed = lastFailedRun.getAndSet(null);
        if (failed == null || !failed.runDate().equals(LocalDate.now(clock))) {
            process();
            return;
        }
        log.info("재시도: 실패한 단계만 다시 실행 {} tradeDate={}", failed.failedSteps(), failed.record().date());
        runSteps(failed.record(), failed.failedSteps());
        log.info("재시도 완료");
    }

    // OCR → Sheet → Telegram → Kista 공통 파이프라인
    private void processPost(ScrapedPost post) {
        var order = ocr.analyze(post.images());
        var record = TradingRecord.of(post, order);
        // 검증 실패 시 시트·매매 알림·KISTA 모두 건너뛴다 — 일부만 반영된 상태를 남기지 않고 07:20 재시도의 OCR 재실행으로 복구
        order.requireSubmittable();
        runSteps(record, EnumSet.allOf(Step.class));
    }

    // 한 단계 실패가 다음 단계(특히 KISTA 주문 전송)를 막지 않도록 실패를 모았다가 마지막에 전파
    // 첫 실패를 대표로 던지고 나머지는 suppressed로 보존 — 스케줄러가 실패 알림·재시도(07:20)를 처리
    private void runSteps(TradingRecord record, Set<Step> steps) {
        var failures = new EnumMap<Step, RuntimeException>(Step.class);
        for (var step : steps) {
            try {
                run(step, record);
                log.info("파이프라인 단계 완료: {} date={}", step.label, record.date());
            } catch (RuntimeException e) {
                log.error("파이프라인 단계 실패: {} date={} (다음 단계는 계속 진행): {}",
                        step.label, record.date(), e.getMessage(), e);
                failures.put(step, e);
            }
        }
        if (failures.isEmpty()) return;

        lastFailedRun.set(new FailedRun(LocalDate.now(clock), record, EnumSet.copyOf(failures.keySet())));
        var errors = failures.values().iterator();
        var first = errors.next();
        errors.forEachRemaining(first::addSuppressed);
        throw first;
    }

    private void run(Step step, TradingRecord record) {
        switch (step) {
            case SHEET -> sheet.update(record);
            case TRADE_NOTIFY -> notify.notify(record);
            case KISTA -> sendToKista(record);
        }
    }

    // KISTA 실패는 KistaException으로 전파 — 삼키면 스케줄러가 성공으로 보고 재시도를 건너뛴다. 실패 알림은 최상위(스케줄러·HTTP 핸들러) 한 곳에서만
    private void sendToKista(TradingRecord record) {
        KistaSendResult result;
        try {
            result = kista.sendOrders(record);
        } catch (RuntimeException e) {
            throw new KistaException("KISTA 전송 실패 tradeDate=" + record.date() + ": " + e.getMessage(), e);
        }
        // 결과 알림은 try 밖 — 알림 문제를 KISTA 실패로 오인하지 않도록
        switch (result) {
            case KistaSendResult.Saved(var id) -> {
                log.info("KISTA 전송 완료 id={} tradeDate={}", id, record.date());
                notify.notifyKistaSuccess(record, id);
            }
            case KistaSendResult.AlreadyStored() -> {
                // 07:00 성공 뒤 재시도 등으로 다른 내용이 이미 있음 — 실패로 두면 재시도가 반복 실패하므로 경고만
                log.warn("KISTA에 다른 내용이 이미 저장돼 이번 값은 반영되지 않음 tradeDate={}", record.date());
                notify.notifyKistaAlreadyStored(record);
            }
        }
    }
}
