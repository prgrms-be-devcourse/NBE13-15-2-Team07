package com.kdt.mock_pay.Client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;

@Slf4j
@Configuration
@EnableConfigurationProperties(MerchantProperties.class)
public class RestClientConfig {

    @Bean
    public RestClient merchantRestClient(MerchantProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());

        return RestClient.builder()
                .baseUrl(properties.baseUrl())
                .defaultHeader("X-API-KEY", properties.apiKey())
                .requestFactory(factory)
                // 우리 서버로 나가는 요청을 전송 직전에 그대로 로그로 남김 (API 키는 찍지 않음)
                .requestInterceptor((request, body, execution) -> {
                    log.info("→ {} {} | Content-Type: {} | body: {}",
                            request.getMethod(), request.getURI(),
                            request.getHeaders().getContentType(),
                            new String(body, StandardCharsets.UTF_8));
                    return execution.execute(request, body);
                })
                .build();
    }
}
