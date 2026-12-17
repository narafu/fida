package com.fida.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class ClockConfig {

    // 실행일 판단 기준 시계 — 스케줄(07:00 KST)과 같은 시간대로 고정해 JVM 기본 시간대에 기대지 않는다
    @Bean
    public Clock clock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }
}
