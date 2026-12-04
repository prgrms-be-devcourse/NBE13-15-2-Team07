package com.kdt.nbe13152team07.payment.client;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;

/**
 * 결제 서버(Mock_Pay)에 "이 통장 번호가 실제로 있는지" 물어본다.
 *
 * Mock_Pay의 통장 조회 API(M8, GET /mock-pay/accounts/{번호})를 부르고 응답 코드만 본다.
 *  - 200 : 있는 통장 (본문은 읽지 않는다)
 *  - 404 : 없는 통장
 *  - 그 외(연결 실패, 타임아웃, 5xx 등) : 확인할 수 없음 → PAYMENT_PROVIDER_UNAVAILABLE
 */
@Component
public class MockPayAccountClient {

    private static final Logger log = LoggerFactory.getLogger(MockPayAccountClient.class);

    private final RestClient restClient;

    public MockPayAccountClient(
            @Value("${payment.mock-pay.base-url:http://127.0.0.1:8081}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    /** 결제 서버에 있는 통장이면 true, 없으면 false. 확인 자체를 못 하면 예외. */
    public boolean exists(String fintechUseNum) {
        try {
            restClient.get()
                    .uri("/mock-pay/accounts/{fintechUseNum}", fintechUseNum)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (HttpClientErrorException.NotFound e) {
            return false;
        } catch (RestClientException e) {
            log.warn("결제 서버 통장 확인 실패: {}", e.getMessage());
            throw new BusinessException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
        }
    }
}
