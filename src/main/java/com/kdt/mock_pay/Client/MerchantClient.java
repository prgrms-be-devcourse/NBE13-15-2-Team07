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

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;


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
            if (isConnectFailure(e)) {
                // 연결이 안 됐으므로 요청은 우리 서버에 닿지 않았음 → 망취소 불필요
                log.warn("{} connection failed (request not delivered). txId={}, cause={}", api, transactionId, e.getMessage());
                return MerchantResponse.unreachable();
            }
            // 연결 뒤 응답 시간 초과 등 : 우리 서버가 받았는지 알 수 없음
            log.warn("{} timeout. txId={}, cause={}", api, transactionId, e.getMessage());
            return MerchantResponse.timeout();
        } catch (RestClientException e) {
            log.error("{} call failed. txId={}", api, transactionId, e);
            return MerchantResponse.of(500, null);
        }
    }

    // 원인 예외를 따라가며 "연결 단계에서 실패"했는지 판단한다.
    // 연결 거부·주소 못 찾음·경로 없음·연결 시간 초과만 해당하고, 읽기 시간 초과 등은 해당하지 않는다.
    private static boolean isConnectFailure(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof ConnectException || t instanceof UnknownHostException || t instanceof NoRouteToHostException) {
                return true;
            }
            if (t instanceof SocketTimeoutException
                    && t.getMessage() != null
                    && t.getMessage().toLowerCase().contains("connect")) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    private MerchantResponseBody readBody(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            return response.bodyTo(MerchantResponseBody.class);
        } catch (Exception e) {
            return null;
        }
    }
}
