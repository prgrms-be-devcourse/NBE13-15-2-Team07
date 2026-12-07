package com.kdt.mock_pay.Client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;

/**
 * 우리 서버로 요청을 보낼 {@link RestClient} 빈을 만드는 설정 클래스.
 *
 * <p>여기서 한 번만 "기본 주소·인증 헤더·타임아웃·요청 로그"를 설정해 두면,
 * {@link MerchantClient}는 경로만 지정해 호출하면 된다.
 *
 * <p>설정값 출처: application.yml → {@link MerchantProperties}
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(MerchantProperties.class) // MerchantProperties를 빈으로 등록하고 yml 값 바인딩
public class RestClientConfig {

    @Bean
    public RestClient merchantRestClient(MerchantProperties properties) {
        // 타임아웃 설정 : 연결 3초 / 응답 읽기 5초 (넘으면 MerchantClient가 timeout 처리)
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());

        return RestClient.builder()
                .baseUrl(properties.baseUrl())                        // 모든 요청의 공통 주소
                .defaultHeader("X-API-KEY", properties.apiKey())      // 모든 요청에 인증 헤더 자동 추가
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
