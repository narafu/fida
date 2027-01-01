package com.fida.adapter.out.ocr;

import com.fida.application.port.output.OcrPort;
import com.fida.application.port.output.OcrReading;
import com.fida.domain.exception.OcrException;
import com.fida.domain.exception.OcrValidationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;

// OCR 재시도 오케스트레이션 — 호출(GeminiClient)·파싱(GeminiResponseParser)·보정(OcrResultReconciler)을 묶는다. 알림 포트는 쓰지 않는다
@Slf4j
@Component
@RequiredArgsConstructor
class GeminiVisionAdapter implements OcrPort {

    private static final int MAX_ATTEMPTS = 3;

    private final GeminiClient client; // Gemini 1회 호출
    private final OcrArchive archive; // 회귀 자료 보관 (실패 무해)
    private final GeminiProperties properties;

    @Override
    public OcrReading analyze(byte[] image) {
        if (image == null) {
            throw new IllegalArgumentException("OCR 대상 이미지가 없습니다");
        }

        // 원본 이미지 보관 (Gemini 호출 전)
        Path archiveRun = archive.begin(image);
        RetryableOcrException lastFailure = null;
        // 값을 놓친 판독들 — 더 나은 응답을 얻지 못하면 마지막 것으로 차단 사유를 정하고, 다시 읽은 결과가 이들과 맞는지 본다
        var incompletes = new ArrayList<OcrResultReconciler.Result>();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                var result = readOnce(image, archiveRun, attempt);
                var rereadReason = result.rereadReason();
                if (rereadReason.isEmpty()) {
                    if (incompletes.stream().noneMatch(result::contradicts)) {
                        return accept(result);
                    }
                    // 앞에서 읽은 주문 행이나 보유 수량이 사라진 채 검증만 통과한 판독을 보내지 않는다 — KISTA에 저장된 값은 고칠 수 없다
                    log.warn("다시 읽은 값이 앞 판독과 어긋나 쓰지 않음 (시도 {}/{}) — {}", attempt, MAX_ATTEMPTS, result.order());
                    continue;
                }
                // 운영 사례(2026-08-14): holdings 관련 필드를 통째로 누락한 채 SELL 주문만 파싱되는 경우가 있어,
                // 남은 시도가 있으면 완전한 응답을 다시 요청한다 — 07:20 전체 재실행까지 가지 않고 이 실행 안에서 복구한다
                incompletes.add(result);
                log.warn("판독에 빠지거나 모순된 값이 있음 (시도 {}/{}) — {}", attempt, MAX_ATTEMPTS, rereadReason.get());
            } catch (RetryableOcrException e) {
                lastFailure = e;
                log.warn("Gemini 응답을 쓸 수 없음 (시도 {}/{}) — {}", attempt, MAX_ATTEMPTS, e.getMessage());
                if (e instanceof GeminiUnavailableException && attempt < MAX_ATTEMPTS) {
                    waitForRecovery(e);
                }
            }
        }

        // 값을 놓친 판독이 있으면 다른 시도의 재시도 대상 실패(503·형식 오류)보다 우선 사용 — 놓친 값이 사유로 남아 전송이 막힌다
        if (!incompletes.isEmpty()) {
            log.warn("{}회 시도에도 완전한 판독을 얻지 못해 값을 놓친 마지막 판독으로 차단 사유를 정함", MAX_ATTEMPTS);
            return accept(incompletes.getLast());
        }
        throw exhausted(lastFailure);
    }

    // 1회 판독 — 매수·매도 표 구조 오류는 방향이 틀린 주문으로 이어질 수 있어 채택하지 않고 실패로 본다
    private OcrResultReconciler.Result readOnce(byte[] image, Path archiveRun, int attempt) {
        String text = client.generate(image);
        // parse 전에 원시 응답 보관 — 파싱 실패·재요청으로 버린 응답도 남긴다
        archive.saveResponse(archiveRun, attempt, text);
        var result = OcrResultReconciler.reconcile(GeminiResponseParser.parse(text));
        if (result.orderTableError() != null) {
            throw new RetryableOcrException(result.orderTableError());
        }
        return result;
    }

    // 전송될 결과의 경고만 돌려준다 — 막히는 날은 사유가 실패 알림 한 건으로 나가고 경고는 로그에만 남는다. 알림은 application이 보낸다
    private static OcrReading accept(OcrResultReconciler.Result result) {
        // 도메인 검증이 막을 결과는 그대로 넘긴다 — 여기서 던지면 진짜 원인(보유·평단 누락 등)이 금액 이상으로 가려진다
        if (!result.order().isSubmittable()) {
            return new OcrReading(result.order(), result.warnings());
        }
        // 같은 이미지는 다시 물어도 거의 같은 답이라 바로 재요청하지 않는다 — 실행 실패로 전파해 07:20에 전체를 다시 탄다
        result.rejection().ifPresent(reason -> {
            throw new OcrValidationException(reason);
        });
        return new OcrReading(result.order(), result.warnings());
    }

    // 중단 요청(종료 등)을 받으면 남은 시도를 포기한다
    private void waitForRecovery(RetryableOcrException cause) {
        try {
            Thread.sleep(properties.retryDelay());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OcrException("Gemini 재시도 대기 중 중단됨", cause);
        }
    }

    // 일시 서버 오류로 끝났으면 마지막 상태 코드로 알린다
    private static OcrException exhausted(RetryableOcrException lastFailure) {
        return lastFailure instanceof GeminiUnavailableException unavailable
                ? new OcrException("Gemini API " + unavailable.status() + " 오류 " + MAX_ATTEMPTS + "회 재시도 후 실패")
                : lastFailure;
    }
}
