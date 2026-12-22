package com.fida.adapter.out.kista;

import com.fida.application.port.output.KistaPort;
import com.fida.domain.exception.KistaException;
import com.fida.domain.model.KistaSendResult;
import com.fida.domain.model.TradingRecord;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

@Slf4j
@Component
@RequiredArgsConstructor
public class KistaAdapter implements KistaPort {

    private static final String INTERNAL_ORDER_PATH = "/api/internal/fida-orders";
    private static final String X_INTERNAL_TOKEN_HEADER = "X-Internal-Token";

    private final RestClient restClient; // 공용 빈 (RestClientConfig)

    @Value("${kista.url}")
    private String baseUrl;
    @Value("${kista.internal-token}")
    private String internalApiToken;

    @Override
    public KistaSendResult sendOrders(TradingRecord record) {
        KistaOrderResponse response;
        try {
            response = post(FidaOrderRequest.of(record));
        } catch (HttpClientErrorException.Conflict e) {
            // 409만 결과로 바꾼다 — (tradeDate, ticker) 유니크에 다른 내용이 이미 저장됨. 재시도해도 같으므로 실패로 두지 않는다
            log.warn("KISTA 409 — 같은 날짜에 다른 주문이 이미 저장됨 tradeDate={}: {}", record.date(), e.getResponseBodyAsString());
            return new KistaSendResult.AlreadyStored();
        } catch (RuntimeException e) {
            // 그 외 실패(다른 4xx·5xx·연결·직렬화)는 모두 실행 실패로 전파해 07:20 재시도를 탄다
            throw failure(record, e.getMessage(), e);
        }
        // 응답은 저장 ID만 사용 — 요청값 에코라 다른 필드 대조는 의미 없음
        if (response == null || response.id() == null) {
            throw failure(record, "KISTA 응답에 id가 없습니다", null);
        }
        return new KistaSendResult.Saved(response.id());
    }

    private KistaOrderResponse post(FidaOrderRequest request) {
        return restClient.post()
                .uri(baseUrl + INTERNAL_ORDER_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .header(X_INTERNAL_TOKEN_HEADER, internalApiToken)
                .body(request)
                .retrieve()
                .body(KistaOrderResponse.class);
    }

    private static KistaException failure(TradingRecord record, String reason, Throwable cause) {
        return new KistaException("KISTA 전송 실패 tradeDate=" + record.date() + ": " + reason, cause);
    }
}
