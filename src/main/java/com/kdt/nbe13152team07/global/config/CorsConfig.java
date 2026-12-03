package com.kdt.nbe13152team07.global.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

// CORS 설정 : 프론트(다른 출처)의 JS가 우리 API 응답을 읽을 수 있도록 허용 규칙을 정함
// Security의 .cors(withDefaults())가 이 Bean을 찾아서 씀
@Configuration
public class CorsConfig {

    // 경로별 CORS 규칙을 담은 Bean 생성
    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins}")List<String> allowedOrigins
            ) {

        CorsConfiguration config = new CorsConfiguration();
        // 허용할 프론트 주소
        config.setAllowedOrigins(allowedOrigins);
        // 우리 API가 쓰는 메서드 + OPTIONS
        config.setAllowedMethods(List.of("GET", "POST", "PATCH", "PUT", "DELETE", "OPTIONS"));
        // Bearer 토큰, JSON 본문
        config.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        // refresh_token 쿠키 주고 받기 허용
        config.setAllowCredentials(true);
        // preflight 결과를 1시간 캐시 -> OPTIONS 요청 횟수 감소
        config.setMaxAge(3600L);

        // /api/**에만 적용 (/oauth2/**는 fetch가 아니라 페이지 이동이라 CORS 대상 아님)
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);


        return source;

    }

}
