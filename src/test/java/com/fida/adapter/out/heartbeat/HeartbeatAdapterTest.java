package com.fida.adapter.out.heartbeat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("HeartbeatAdapter 테스트")
class HeartbeatAdapterTest {

    private static final String HEARTBEAT_URL = "https://hc-ping.com/test-uuid";

    private MockRestServiceServer mockServer; // 기대 요청이 없으면 호출 시 실패해 "상호작용 없음"도 검증
    private HeartbeatAdapter adapter;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        adapter = new HeartbeatAdapter(builder.build());
    }

    @Test
    @DisplayName("url이 설정돼 있으면 ping()이 GET 요청을 보낸다")
    void ping_urlSet_sendsGetRequest() {
        ReflectionTestUtils.setField(adapter, "url", HEARTBEAT_URL);
        mockServer.expect(requestTo(HEARTBEAT_URL)).andExpect(method(HttpMethod.GET)).andRespond(withSuccess());

        adapter.ping();

        mockServer.verify();
    }

    @Test
    @DisplayName("url이 빈 문자열이면 ping()은 요청을 보내지 않는다")
    void ping_urlBlank_skipsWithoutInteraction() {
        ReflectionTestUtils.setField(adapter, "url", "");

        adapter.ping();

        mockServer.verify();
    }

    @Test
    @DisplayName("url이 null이면 ping()은 요청을 보내지 않는다")
    void ping_urlNull_skipsWithoutInteraction() {
        ReflectionTestUtils.setField(adapter, "url", null);

        adapter.ping();

        mockServer.verify();
    }

    @Test
    @DisplayName("네트워크 오류여도 ping()은 예외를 삼킨다")
    void ping_networkFailure_swallowedNotThrown() {
        ReflectionTestUtils.setField(adapter, "url", HEARTBEAT_URL);
        mockServer.expect(requestTo(HEARTBEAT_URL))
                .andRespond(request -> { throw new ResourceAccessException("timeout"); });

        assertThatCode(() -> adapter.ping()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("5xx 응답이어도 ping()은 예외를 삼킨다")
    void ping_serverError_swallowedNotThrown() {
        ReflectionTestUtils.setField(adapter, "url", HEARTBEAT_URL);
        mockServer.expect(requestTo(HEARTBEAT_URL)).andRespond(withServerError());

        assertThatCode(() -> adapter.ping()).doesNotThrowAnyException();
    }
}
