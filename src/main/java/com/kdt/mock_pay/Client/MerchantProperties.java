package com.kdt.mock_pay.Client;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 우리 서버(가맹점) 연동 설정값 묶음.
 *
 * <p>application.yml의 {@code mock-pay.merchant.*} 값이 자동으로 이 record에 채워진다.
 * {@link RestClientConfig}가 이 값으로 HTTP 클라이언트를 만들고,
 * StubMerchantController도 같은 apiKey로 요청을 검증한다.
 */
// application.yml의 mock-pay.merchant.* 값을 담음
@ConfigurationProperties(prefix = "mock-pay.merchant")
public record MerchantProperties(
        String baseUrl,          // http://localhost:8080
        String apiKey,           // X-API-KEY 헤더 값
        Duration connectTimeout, // 3s
        Duration readTimeout     // 5s
) {
}
