package com.fida.adapter.in.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.net.InetAddress;

// 주문 API는 같은 컨테이너(docker exec)나 로컬 실행에서만 부른다 — 네트워크를 함께 쓰는 다른 컨테이너의 호출을 거절한다
@Configuration
class LoopbackOnlyConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new LoopbackOnlyInterceptor()).addPathPatterns("/api/**");
    }

    private static final class LoopbackOnlyInterceptor implements HandlerInterceptor {

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
            // 실제 연결 주소로 판단한다 — 전달 헤더는 application.yml(forward-headers-strategy: none)에서 무시한다
            if (InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()) {
                return true;
            }
            response.sendError(HttpStatus.FORBIDDEN.value());
            return false;
        }
    }
}
