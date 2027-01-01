package com.fida.adapter.out.notify;

import com.fida.domain.exception.NotifyException;
import com.fida.domain.model.ParsedOrder;
import com.fida.domain.model.ScrapedPost;
import com.fida.domain.model.TradingRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasLength;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("TelegramAdapter 예비 웹훅 테스트")
class TelegramAdapterFallbackTest {

    private static final String TELEGRAM_URL = "https://api.telegram.org/bottest-token/sendMessage";
    private static final String WEBHOOK_URL = "https://discord.test/api/webhooks/1/secret";

    private MockRestServiceServer mockServer;
    private TelegramAdapter adapter;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        var restClient = builder.build();
        adapter = new TelegramAdapter(new TelegramClient(restClient, new TelegramProperties("test-token", "1")),
                new WebhookClient(restClient, new WebhookProperties(WEBHOOK_URL)));
    }

    private TradingRecord record() {
        var post = new ScrapedPost("매매표", LocalDate.of(2027, 1, 5), "https://fanding.kr/1", new byte[0]);
        return TradingRecord.of(post, new ParsedOrder(List.of(), List.of(), null, null, null, 0));
    }

    private void telegramResponds(ResponseCreator response) {
        mockServer.expect(requestTo(TELEGRAM_URL)).andExpect(method(HttpMethod.POST)).andRespond(response);
    }

    @Test
    @DisplayName("웹훅이 있으면 텔레그램과 함께 보내고, 멘션을 끈 Discord 본문을 쓴다")
    void sends_to_both() {
        telegramResponds(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(WEBHOOK_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.content", containsString("Fanding 매매표 판독 완료")))
                .andExpect(jsonPath("$.allowed_mentions.parse").isEmpty())
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        adapter.notify(record());

        mockServer.verify();
    }

    @Test
    @DisplayName("텔레그램이 막혀도 웹훅이 받으면 매매 알림은 실패가 아니다")
    void telegram_fails_webhook_succeeds() {
        telegramResponds(withStatus(HttpStatus.FORBIDDEN));
        mockServer.expect(requestTo(WEBHOOK_URL))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        assertThatCode(() -> adapter.notify(record())).doesNotThrowAnyException();
        mockServer.verify();
    }

    @Test
    @DisplayName("웹훅만 실패하면 매매 알림은 실패가 아니다")
    void webhook_fails_telegram_succeeds() {
        telegramResponds(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(WEBHOOK_URL))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        assertThatCode(() -> adapter.notify(record())).doesNotThrowAnyException();
        mockServer.verify();
    }

    @Test
    @DisplayName("둘 다 실패하면 매매 알림 실패를 던지고, 웹훅 주소는 메시지에 남기지 않는다")
    void both_fail() {
        telegramResponds(withStatus(HttpStatus.FORBIDDEN));
        mockServer.expect(requestTo(WEBHOOK_URL))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> adapter.notify(record()))
                .isInstanceOf(NotifyException.class)
                .hasMessageContaining("텔레그램 알림 실패")
                .satisfies(e -> {
                    assertThat(e.getSuppressed()).hasSize(1);
                    assertThat(e.getSuppressed()[0].getMessage()).contains("웹훅 알림 실패").doesNotContain("secret");
                });
        mockServer.verify();
    }

    @Test
    @DisplayName("부가 알림은 둘 다 실패해도 예외를 던지지 않는다")
    void quiet_alerts_swallow_both_failures() {
        telegramResponds(withStatus(HttpStatus.FORBIDDEN));
        mockServer.expect(requestTo(WEBHOOK_URL))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatCode(() -> adapter.notifyApplicationFailure("FIDA scheduler", new RuntimeException("x")))
                .doesNotThrowAnyException();
        mockServer.verify();
    }

    @Test
    @DisplayName("웹훅 본문은 1,900자에서 글자 단위로 자른다")
    void webhook_truncates_long_message() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(WEBHOOK_URL))
                .andExpect(jsonPath("$.content").value(hasLength(1901)))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        new WebhookClient(builder.build(), new WebhookProperties(WEBHOOK_URL)).send("가".repeat(2500));

        server.verify();
    }
}
