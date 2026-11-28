package com.kdt.mock_pay.Client;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(MerchantProperties.class)   // MerchantProperties를 빈으로 등록
public class RestClientConfig {

    @Bean
    public RestClient merchantRestClient(MerchantProperties properties) {
        // 타임아웃 : 연결 3초, 응답 5초 (명세서 5장)
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());

        return RestClient.builder()
                .baseUrl(properties.baseUrl())
                .defaultHeader("X-API-KEY", properties.apiKey())   // 모든 요청에 API 키
                .requestFactory(factory)
                .build();
    }
}
