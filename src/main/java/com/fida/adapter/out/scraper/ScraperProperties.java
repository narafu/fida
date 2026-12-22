package com.fida.adapter.out.scraper;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

// 기본값(컨테이너 이름)은 application.yml에 있다 — 빈 값으로 덮어쓰면 기동 실패
@Validated
@ConfigurationProperties(prefix = "fanding.scraper")
record ScraperProperties(
        @NotBlank String url // playwright-server 스크래핑 주소
) {
}
