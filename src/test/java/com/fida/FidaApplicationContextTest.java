package com.fida;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

// 빈 배선 오류(이름으로 고르는 RestClient, @Lazy 3단 누락, 필수 설정 누락)를 배포 뒤 기동이 아니라 CI에서 잡는다
// 스케줄러는 끄고(07:00 실행 예약 방지) 외부 호출 없이 컨텍스트 기동만 확인한다 — 값은 application-test.yml
@SpringBootTest(properties = "fida.scheduler.enabled=false")
@ActiveProfiles("test")
@DisplayName("애플리케이션 컨텍스트 기동 테스트")
class FidaApplicationContextTest {

    @Autowired
    private ApplicationContext context;

    @Test
    @DisplayName("test 프로필로 모든 빈이 생성된다")
    void contextLoads() {
    }

    @Test
    @DisplayName("스크래퍼만 긴 타임아웃 RestClient를, 나머지 어댑터는 공용 RestClient를 주입받는다")
    void restClientWiring() {
        var shared = context.getBean("restClient", RestClient.class);
        var scraper = context.getBean("scraperRestClient", RestClient.class);
        assertThat(scraper).isNotSameAs(shared);

        assertThat(injectedRestClient("fandingScraperAdapter", "scraperRestClient")).isSameAs(scraper);
        // 어댑터 클래스는 패키지 전용이라 타입 대신 빈 이름으로 꺼낸다
        Stream.of("telegramClient", "geminiClient", "heartbeatAdapter", "kistaAdapter")
                .forEach(bean -> assertThat(injectedRestClient(bean, "restClient"))
                        .as(bean)
                        .isSameAs(shared));
    }

    private Object injectedRestClient(String beanName, String field) {
        return ReflectionTestUtils.getField(context.getBean(beanName), field);
    }
}
