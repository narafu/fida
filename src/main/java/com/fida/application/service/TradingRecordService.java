package com.fida.application.service;

import com.fida.domain.exception.KistaException;
import com.fida.domain.exception.StalePostException;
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
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class TradingRecordService implements ProcessTradingRecordUseCase {

    private final ScraperPort scraper;
    private final OcrPort ocr;
    private final SheetPort sheet;
    private final NotifyPort notify;
    private final KistaPort kista;
    private final Clock clock; // 실행일(KST) 판단 기준 — ClockConfig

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
        long startedAt = System.currentTimeMillis();
        var post = scraper.scrape();
        requireNotStale(post);
        processPost(post);
        // 서버 로그만으로 실행 결과를 확인할 수 있도록 전체 완료·소요 시간 기록
        log.info("파이프라인 완료 ({}ms)", System.currentTimeMillis() - startedAt);
    }

    // 새 글이 아직 없으면 스크래퍼는 직전 글을 돌려준다 — 그대로 처리하면 어제 값이 다시 반영되고 성공으로 끝나 재시도가 돌지 않는다
    // 제목 날짜는 그 글이 다루는 거래일이라 실행일과 같거나 뒤다(토요일 실행은 다음 월요일 글). 실행일보다 이르면 지난 글로 보고 OCR 전에 실패시킨다
    private void requireNotStale(ScrapedPost post) {
        LocalDate runDate = LocalDate.now(clock);
        if (post.postDate().isBefore(runDate)) {
            throw new StalePostException("새 게시글 없음: 최신 글 날짜 " + post.postDate()
                    + "가 실행일 " + runDate + "보다 이릅니다 (title=" + post.postTitle() + ", url=" + post.postUrl() + ")");
        }
    }

    // OCR → Sheet → Telegram → Kista 공통 파이프라인
    private void processPost(ScrapedPost post) {
        var order = ocr.analyze(post.images());
        var record = TradingRecord.of(post, order);
        // 검증 실패 시 시트·매매 알림·KISTA 모두 건너뛴다 — 일부만 반영된 상태를 남기지 않고 07:20 재시도의 OCR 재실행으로 복구
        order.requireSubmittable();

        // 시트·매매 알림 실패가 KISTA 주문 전송을 막지 않도록 실패를 모았다가 KISTA 이후 전파
        var failures = new ArrayList<RuntimeException>();
        runIsolated("시트 기록 date=" + record.date(), () -> sheet.update(record), failures);
        runIsolated("매매 알림", () -> notify.notify(record), failures);
        runIsolated("KISTA 전송", () -> sendToKista(record), failures);

        // 첫 실패를 대표로 던지고 나머지는 suppressed로 보존 — 스케줄러가 실패 알림·재시도(07:20)를 처리
        if (!failures.isEmpty()) {
            var first = failures.getFirst();
            failures.stream().skip(1).forEach(first::addSuppressed);
            throw first;
        }
    }

    private void runIsolated(String stepName, Runnable step, List<RuntimeException> failures) {
        try {
            step.run();
            log.info("파이프라인 단계 완료: {}", stepName);
        } catch (RuntimeException e) {
            log.error("파이프라인 단계 실패: {} (다음 단계는 계속 진행): {}", stepName, e.getMessage(), e);
            failures.add(e);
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
