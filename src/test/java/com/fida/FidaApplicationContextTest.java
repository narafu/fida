package com.fida;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

// 빈 배선 오류(final+@Value, @Lazy 3단 누락, 필수 설정 누락)를 배포 뒤 기동이 아니라 CI에서 잡는다
// 스케줄러는 끄고(07:00 실행 예약 방지) 외부 호출 없이 컨텍스트 기동만 확인한다 — 값은 application-test.yml
@SpringBootTest(properties = "fida.scheduler.enabled=false")
@ActiveProfiles("test")
@DisplayName("애플리케이션 컨텍스트 기동 테스트")
class FidaApplicationContextTest {

    @Test
    @DisplayName("test 프로필로 모든 빈이 생성된다")
    void contextLoads() {
    }
}
