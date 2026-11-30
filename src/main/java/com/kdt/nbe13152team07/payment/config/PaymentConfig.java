package com.kdt.nbe13152team07.payment.config;

import com.kdt.nbe13152team07.payment.security.ApiKeyAuthFilter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(PaymentProperties.class)   // PaymentProperties를 빈으로 등록
public class PaymentConfig {

    // @Component인 Filter는 스프링 부트가 일반 서블릿 필터로도 자동 등록함
    // → 시큐리티 체인 밖에서 한 번 더 돌지 않게 자동 등록을 끔 (시큐리티 체인에만 넣음)
    @Bean
    public FilterRegistrationBean<ApiKeyAuthFilter> apiKeyAuthFilterRegistration(ApiKeyAuthFilter filter) {
        FilterRegistrationBean<ApiKeyAuthFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}