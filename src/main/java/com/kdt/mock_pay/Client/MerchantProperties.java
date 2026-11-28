package com.kdt.mock_pay.Client;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

// application.yml의 mock-pay.merchant.* 값을 담음
@ConfigurationProperties(prefix = "mock-pay.merchant")
public record MerchantProperties(
        String baseUrl,          // http://localhost:8080
        String apiKey,           // X-API-KEY 헤더 값
        Duration connectTimeout, // 3s
        Duration readTimeout     // 5s
) {
}