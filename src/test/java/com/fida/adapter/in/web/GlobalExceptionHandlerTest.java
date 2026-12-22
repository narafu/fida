package com.fida.adapter.in.web;

import com.fida.application.port.input.ProcessTradingRecordUseCase;
import com.fida.domain.exception.KistaException;
import com.fida.domain.exception.NotifyException;
import com.fida.domain.exception.OcrException;
import com.fida.domain.exception.OcrValidationException;
import com.fida.domain.exception.RunInProgressException;
import com.fida.domain.exception.ScraperException;
import com.fida.domain.exception.StalePostException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.stream.Stream;

import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 핸들러 메서드를 직접 부르지 않고 실제 요청으로 검증한다 — 상속 관계인 예외가 어느 핸들러로 가는지까지 확인된다
@Execution(ExecutionMode.SAME_THREAD)
@WebMvcTest(FidaOrderController.class)
@DisplayName("GlobalExceptionHandler 테스트")
class GlobalExceptionHandlerTest {

    @Autowired MockMvc mvc;
    @MockitoBean ProcessTradingRecordUseCase useCase;

    @ParameterizedTest(name = "{0} → {1} {2}")
    @MethodSource("failures")
    @DisplayName("실행 실패는 예외 종류에 맞는 ProblemDetail로 바뀐다")
    void maps_failure_to_problem_detail(Throwable failure, int status, String title, String detail) throws Exception {
        doThrow(failure).when(useCase).runManually();

        mvc.perform(post("/api/fida/orders"))
                .andExpect(status().is(status))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value(title))
                .andExpect(jsonPath("$.detail").value(detail));
    }

    static Stream<Arguments> failures() {
        return Stream.of(
                arguments(new RunInProgressException(), 409, "Run In Progress", "다른 실행이 진행 중이라 이번 실행을 거절했습니다"),
                arguments(new ScraperException("Fanding 로그인 실패"), 503, "Scraper Unavailable", "Fanding 로그인 실패"),
                arguments(new StalePostException("새 게시글 없음"), 503, "No New Post", "새 게시글 없음"),
                arguments(new OcrValidationException("금액 이상"), 422, "OCR Result Invalid", "OCR 결과 검증 실패(알림·KISTA 전송 보류): 금액 이상"),
                arguments(new OcrException("Gemini JSON 파싱 실패"), 503, "OCR Failed", "Gemini JSON 파싱 실패"),
                arguments(new KistaException("KISTA 전송 실패", null), 503, "KISTA Send Failed", "KISTA 전송 실패"),
                arguments(new NotifyException("텔레그램 원문 사유", null), 503, "Notify Unavailable", "텔레그램 알림 실패"),
                // 내부 오류는 원인 메시지를 응답에 노출하지 않는다
                arguments(new IllegalStateException("내부 상태 비밀"), 500, "Internal Server Error", "Internal server error"),
                arguments(new IllegalArgumentException("내부 인자 비밀"), 500, "Internal Server Error", "Internal server error"),
                arguments(new NoClassDefFoundError("내부 클래스 비밀"), 500, "Internal Server Error", "Internal server error"));
    }

    @Test
    @DisplayName("없는 경로·잘못된 메서드는 Spring 기본 4xx로 응답한다")
    void keeps_spring_standard_client_errors() throws Exception {
        mvc.perform(get("/missing")).andExpect(status().isNotFound());
        mvc.perform(get("/api/fida/orders")).andExpect(status().isMethodNotAllowed());
    }
}
