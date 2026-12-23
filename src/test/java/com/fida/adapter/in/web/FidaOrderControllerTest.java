package com.fida.adapter.in.web;

import com.fida.application.port.input.ProcessTradingRecordUseCase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 병렬 실행 시 공유 목 빈 상태가 섞이므로 메서드를 순차 실행
@Execution(ExecutionMode.SAME_THREAD)
@WebMvcTest(FidaOrderController.class)
@DisplayName("FidaOrderController 테스트")
class FidaOrderControllerTest {

    @Autowired MockMvc mvc;
    @MockitoBean ProcessTradingRecordUseCase useCase;

    @Test
    @DisplayName("POST /orders는 204를 반환하고 파이프라인을 1회 실행한다")
    void trigger_returns204() throws Exception {
        mvc.perform(post("/api/fida/orders")).andExpect(status().isNoContent());

        verify(useCase).runManually();
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "::1", "0:0:0:0:0:0:0:1"})
    @DisplayName("같은 컨테이너에서 온 요청은 허용한다")
    void trigger_allows_loopback(String remoteAddress) throws Exception {
        mvc.perform(post("/api/fida/orders").with(from(remoteAddress))).andExpect(status().isNoContent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"172.18.0.5", "10.0.0.7", "fd00::5"})
    @DisplayName("다른 컨테이너에서 온 요청은 403으로 거절하고 실행하지 않는다 — 전달 헤더로 속일 수 없다")
    void trigger_rejects_other_hosts(String remoteAddress) throws Exception {
        mvc.perform(post("/api/fida/orders").with(from(remoteAddress))
                        .header("X-Forwarded-For", "127.0.0.1")
                        .header("Forwarded", "for=127.0.0.1"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(useCase);
    }

    private static RequestPostProcessor from(String remoteAddress) {
        return request -> {
            request.setRemoteAddr(remoteAddress);
            return request;
        };
    }
}
