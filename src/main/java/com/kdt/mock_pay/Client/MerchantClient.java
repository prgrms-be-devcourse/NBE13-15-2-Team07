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

    // X1 : 승인 결제 전송
    public MerchantResponse sendApproved(ApprovedPaymentPayload payload) {
        RestClient.RequestHeadersSpec<?> request = merchantRestClient.post()
                .uri("/api/external/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload);
        return execute(request, "X1", payload.transactionId());
    }

    // X2 : 승인 취소 전송 (본문 없음) — M5 취소, 타임아웃 망취소에서 사용
    public MerchantResponse sendCanceled(String transactionId) {
        RestClient.RequestHeadersSpec<?> request = merchantRestClient.post()
                .uri("/api/external/payments/{transactionId}/cancel", transactionId);
        return execute(request, "X2", transactionId);
    }

    // 공통 : 호출하고 응답을 MerchantResponse로 정리 (재시도 없음)
    private MerchantResponse execute(RestClient.RequestHeadersSpec<?> request, String api, String transactionId) {
        try {
            return request.exchange((req, response) -> MerchantResponse.of(
                    response.getStatusCode().value(),
                    readBody(response)));
        } catch (ResourceAccessException e) {
            log.warn("{} timeout or connection failure. txId={}", api, transactionId, e);
            return MerchantResponse.timeout();
        } catch (RestClientException e) {
            log.error("{} call failed. txId={}", api, transactionId, e);
            return MerchantResponse.of(500, null);
        }
    }

    private MerchantResponseBody readBody(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            return response.bodyTo(MerchantResponseBody.class);
        } catch (Exception e) {
            return null;
        }
    }
}
