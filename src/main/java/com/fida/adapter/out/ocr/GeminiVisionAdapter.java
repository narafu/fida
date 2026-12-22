package com.fida.adapter.out.ocr;

import com.fida.application.port.output.NotifyPort;
import com.fida.application.port.output.OcrPort;
import com.fida.domain.exception.OcrException;
import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.model.ParsedOrder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

// OCR 재시도 오케스트레이션 — 호출(GeminiClient)·파싱(GeminiResponseParser)·보정(OcrResultReconciler)을 묶는다
@Slf4j
@Component
@RequiredArgsConstructor
class GeminiVisionAdapter implements OcrPort {

    private static final int MAX_ATTEMPTS = 3;

    private final GeminiClient client; // Gemini 1회 호출
    private final NotifyPort notifyPort; // OCR 경고 알림 (실패 알림은 TradingRunService가 보낸다)
    private final OcrArchive archive; // 회귀 자료 보관 (실패 무해)
    private final GeminiProperties properties;

    @Override
    public ParsedOrder analyze(byte[] image) {
        if (image == null) {
            throw new IllegalArgumentException("OCR 대상 이미지가 없습니다");
        }

        // 원본 이미지 보관 (Gemini 호출 전)
        Path archiveRun = archive.begin(image);
        RetryableOcrException lastFailure = null;
        // 보유 수량 누락이 의심되는 직전 결과 — 더 나은 응답을 얻지 못하면 이 값을 쓴다
        OcrResultReconciler.Result suspicious = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                var result = readOnce(image, archiveRun, attempt);
                if (!result.order().hasSellWithoutHoldings()) {
                    return accept(result);
                }
                // 운영 사례(2026-08-14): holdings 관련 필드를 통째로 누락한 채 SELL 주문만 파싱되는 경우가 있어,
                // 남은 시도가 있으면 완전한 응답을 다시 요청한다
                suspicious = result;
                log.warn("holdings=0인데 SELL 주문 존재 (시도 {}/{})", attempt, MAX_ATTEMPTS);
            } catch (RetryableOcrException e) {
                lastFailure = e;
                log.warn("Gemini 응답을 쓸 수 없음 (시도 {}/{}) — {}", attempt, MAX_ATTEMPTS, e.getMessage());
                if (e instanceof GeminiUnavailableException && attempt < MAX_ATTEMPTS) {
                    waitForRecovery(e);
                }
            }
        }

        // 확보한 결과가 있으면 다른 시도의 실패 유형과 무관하게 우선 반환 — 전송 여부는 도메인 검증이 정한다
        if (suspicious != null) {
            log.warn("{}회 시도에도 holdings를 확인하지 못해 누락 의심 결과를 사용", MAX_ATTEMPTS);
            return accept(suspicious);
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

    // 최종 채택한 결과의 경고만 알림 — 재요청으로 버린 시도의 경고는 로그로만 남는다
    private ParsedOrder accept(OcrResultReconciler.Result result) {
        result.warnings().forEach(notifyPort::notifyOcrWarning);
        // 같은 이미지는 다시 물어도 거의 같은 답이라 바로 재요청하지 않는다 — 실행 실패로 전파해 07:20에 전체를 다시 탄다
        // 보유 수량 누락 의심 결과는 도메인 검증이 막는다 — 여기서 던지면 진짜 원인이 금액 이상으로 가려진다
        if (result.implausibleCycleStart() != null && !result.order().hasSellWithoutHoldings()) {
            throw new OcrValidationException(result.implausibleCycleStart());
        }
        return result.order();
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

    private static OcrException exhausted(RetryableOcrException lastFailure) {
        return lastFailure instanceof GeminiUnavailableException
                ? new OcrException("Gemini API 503 오류 " + MAX_ATTEMPTS + "회 재시도 후 실패", lastFailure.getCause())
                : lastFailure;
    }
}
