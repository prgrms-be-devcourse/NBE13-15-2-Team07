package com.kdt.mock_pay.Client;

import com.kdt.mock_pay.Client.dto.ApprovedPaymentPayload;
import com.kdt.mock_pay.Client.dto.MerchantResponse;
import com.kdt.mock_pay.Client.dto.MerchantResponseBody;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Slf4j
@Component
@RequiredArgsConstructor
public class MerchantClient {

    private final RestClient merchantRestClient;

    // X1 : 승인 결제 전송 (재시도 없음)
    public MerchantResponse sendApproved(ApprovedPaymentPayload payload) {
        try {
            return merchantRestClient.post()
                    .uri("/api/external/payments")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    // exchange : 4xx·5xx도 예외로 던지지 않고 직접 상태 코드를 읽음
                    .exchange((request, response) -> MerchantResponse.of(
                            response.getStatusCode().value(),
                            readBody(response)));
        } catch (ResourceAccessException e) {
            // 연결 실패, 연결 3초·응답 5초 초과
            log.warn("X1 timeout or connection failure. txId={}", payload.transactionId(), e);
            return MerchantResponse.timeout();
        } catch (RestClientException e) {
            log.error("X1 call failed. txId={}", payload.transactionId(), e);
            return MerchantResponse.of(500, null);
        }
    }

    // 본문이 비었거나 JSON이 아니어도 실패로 만들지 않음 (상태 코드만으로 판단 가능)
    private MerchantResponseBody readBody(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            return response.bodyTo(MerchantResponseBody.class);
        } catch (Exception e) {
            return null;
        }
    }
}
