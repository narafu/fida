package com.fida.adapter.out.kista;

import com.fida.domain.model.KistaSendResult;
import com.fida.domain.model.TradingRecord;
import com.fida.domain.port.out.KistaPort;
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

    private static final String SYMBOL = "SOXL";
    private static final String INTERNAL_ORDER_PATH = "/api/internal/fida-orders";
    private static final String X_INTERNAL_TOKEN_HEADER = "X-Internal-Token";

    private final RestClient restClient; // 공용 빈 (RestClientConfig)

    @Value("${kista.url}")
    private String baseUrl;
    @Value("${kista.internal-token}")
    private String internalApiToken;

    @Override
    public KistaSendResult sendOrders(TradingRecord record) {
        var request = FidaOrderRequest.of(record, SYMBOL);

        // 4xx/5xx는 기본 상태 핸들러가 HttpClientErrorException/HttpServerErrorException으로 던진다
        KistaOrderResponse response;
        try {
            response = restClient.post()
                    .uri(baseUrl + INTERNAL_ORDER_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(X_INTERNAL_TOKEN_HEADER, internalApiToken)
                    .body(request)
                    .retrieve()
                    .body(KistaOrderResponse.class);
        } catch (HttpClientErrorException.Conflict e) {
            // 409만 결과로 바꾼다 — (tradeDate, ticker) 유니크에 다른 내용이 이미 저장됨. 재시도해도 같으므로 실패로 두지 않는다. 다른 4xx는 그대로 실패
            log.warn("KISTA 409 — 같은 날짜에 다른 주문이 이미 저장됨 tradeDate={}: {}", record.date(), e.getResponseBodyAsString());
            return new KistaSendResult.AlreadyStored();
        }
        // 응답은 저장 ID만 사용 — 요청값 에코라 다른 필드 대조는 의미 없음
        if (response == null || response.id() == null) {
            throw new IllegalStateException("KISTA 응답에 id가 없습니다");
        }
        return new KistaSendResult.Saved(response.id());
    }
}
