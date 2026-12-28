package com.fida.adapter.out.heartbeat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

// 핑 실패 로그를 콘솔 출력으로 확인하므로 다른 테스트와 겹쳐 돌리지 않는다 — 병렬로 돌면 출력 캡처가 로그를 놓쳐 가끔 실패했다
@Isolated
@DisplayName("HeartbeatAdapter 테스트")
class HeartbeatAdapterTest {

    private static final String HEARTBEAT_URL = "https://hc-ping.com/test-uuid";

    private MockRestServiceServer mockServer; // 기대 요청이 없으면 호출 시 실패해 "상호작용 없음"도 검증
    private RestClient restClient;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
    }

    private HeartbeatAdapter adapterWith(String url) {
        return new HeartbeatAdapter(restClient, new HeartbeatProperties(url));
    }

    @Test
    @DisplayName("url이 설정돼 있으면 ping()이 GET 요청을 보낸다")
    void ping_urlSet_sendsGetRequest() {
        var adapter = adapterWith(HEARTBEAT_URL);
        mockServer.expect(requestTo(HEARTBEAT_URL)).andExpect(method(HttpMethod.GET)).andRespond(withSuccess());

        adapter.ping();

        mockServer.verify();
    }

    @Test
    @DisplayName("url이 빈 문자열이면 ping()은 요청을 보내지 않는다")
    void ping_urlBlank_skipsWithoutInteraction() {
        var adapter = adapterWith("");

        adapter.ping();

        mockServer.verify();
    }

    @Test
    @DisplayName("url이 null이면 ping()은 요청을 보내지 않는다")
    void ping_urlNull_skipsWithoutInteraction() {
        var adapter = adapterWith(null);

        adapter.ping();

        mockServer.verify();
    }

    @Test
    @DisplayName("네트워크 오류여도 ping()은 예외를 삼킨다")
    void ping_networkFailure_swallowedNotThrown() {
        var adapter = adapterWith(HEARTBEAT_URL);
        mockServer.expect(requestTo(HEARTBEAT_URL))
                .andRespond(request -> { throw new ResourceAccessException("timeout"); });

        assertThatCode(() -> adapter.ping()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("5xx 응답이어도 ping()은 예외를 삼킨다")
    void ping_serverError_swallowedNotThrown() {
        var adapter = adapterWith(HEARTBEAT_URL);
        mockServer.expect(requestTo(HEARTBEAT_URL)).andRespond(withServerError());

        assertThatCode(() -> adapter.ping()).doesNotThrowAnyException();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("핑 실패 로그에 주소를 남기지 않는다")
    void ping_failureLog_masksUrl(CapturedOutput output) {
        // Spring은 오류 메시지에서 쿼리를 떼므로 설정한 주소와 글자가 다르다
        String urlWithQuery = HEARTBEAT_URL + "?rid=1";
        mockServer.expect(requestTo(urlWithQuery)).andRespond(request -> {
            throw new ResourceAccessException("I/O error on GET request for \"" + HEARTBEAT_URL + "\"");
        });

        adapterWith(urlWithQuery).ping();

        assertThat(output).contains("heartbeat 핑 실패: ResourceAccessException").doesNotContain("test-uuid");
    }
}
