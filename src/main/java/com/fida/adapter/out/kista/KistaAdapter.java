package com.fida.adapter.out.kista;

import com.fida.domain.model.TradingRecord;
import com.fida.domain.port.out.KistaPort;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.UUID;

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
    public UUID sendOrders(TradingRecord record) {
        var request = FidaOrderRequest.of(record, SYMBOL);

        // 4xx/5xx는 기본 상태 핸들러가 HttpClientErrorException/HttpServerErrorException으로 던진다
        var response = restClient.post()
                .uri(baseUrl + INTERNAL_ORDER_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .header(X_INTERNAL_TOKEN_HEADER, internalApiToken)
                .body(request)
                .retrieve()
                .body(KistaOrderResponse.class);
        // 응답은 저장 ID만 사용 — 요청값 에코라 다른 필드 대조는 의미 없음
        if (response == null || response.id() == null) {
            throw new IllegalStateException("KISTA 응답에 id가 없습니다");
        }
        return response.id();
    }
}
