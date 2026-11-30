package com.kdt.nbe13152team07.payment.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

// application.yaml의 payment.api-key 값을 담는다 (값은 환경변수 PAYMENT_API_KEY)
@Validated
@ConfigurationProperties("payment")
public record PaymentProperties(
        @NotBlank String apiKey   // 비어 있으면 서버가 뜰 때 바로 실패 (빈 키로 운영되는 것 방지)
) {
}