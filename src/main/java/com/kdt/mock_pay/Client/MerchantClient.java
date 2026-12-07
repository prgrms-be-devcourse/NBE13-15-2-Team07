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


/**
 * "우리 서버(가맹점)"로 결제 결과를 전달하는 HTTP 클라이언트.
 *
 * <p>모의 결제 서버가 결제를 승인·취소하면, 그 사실을 우리 서버에 알려야 한다. 이 호출을 담당한다.
 * <ul>
 *   <li>X1 : 승인된 결제 전송   (POST /api/external/payments)</li>
 *   <li>X2 : 승인 취소 전송     (POST /api/external/payments/{transactionId}/cancel)</li>
 * </ul>
 *
 * <p>연동 흐름:
 * <pre>
 *  PaymentService ──▶ MerchantClient ──(RestClientConfig의 RestClient)──▶ 우리 서버
 *                          │
 *                          └─ 응답/예외를 MerchantResponse 하나로 정리해서 돌려줌
 * </pre>
 * 이 클래스는 예외를 밖으로 던지지 않는다. 성공·4xx·5xx·타임아웃·연결 실패를 모두
 * {@link MerchantResponse}로 바꿔 주므로, 서비스는 결과값만 보고 분기하면 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MerchantClient {

    /** RestClientConfig가 만든 빈 (기본 URL·API 키 헤더·타임아웃이 이미 설정되어 있음) */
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
            // exchange : 4xx·5xx여도 예외를 던지지 않고 상태 코드와 본문을 그대로 받아 온다
            return request.exchange((req, response) -> MerchantResponse.of(
                    response.getStatusCode().value(),
                    readBody(response)));
        } catch (ResourceAccessException e) {
            // 네트워크 계층 예외 : 연결 단계 실패인지, 연결 뒤 응답 지연인지에 따라 결과가 갈린다
            if (isConnectFailure(e)) {
                // 연결이 안 됐으므로 요청은 우리 서버에 닿지 않았음 → 망취소 불필요
                log.warn("{} connection failed (request not delivered). txId={}, cause={}", api, transactionId, e.getMessage());
                return MerchantResponse.unreachable();
            }
            // 연결 뒤 응답 시간 초과 등 : 우리 서버가 받았는지 알 수 없음
            log.warn("{} timeout. txId={}, cause={}", api, transactionId, e.getMessage());
            return MerchantResponse.timeout();
        } catch (RestClientException e) {
            // 그 밖의 호출 오류(직렬화 실패 등)는 500으로 취급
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
            // 같은 SocketTimeoutException이어도 메시지에 "connect"가 있으면 연결 시간 초과, 아니면 읽기 시간 초과
            if (t instanceof SocketTimeoutException
                    && t.getMessage() != null
                    && t.getMessage().toLowerCase().contains("connect")) {
                return true;
            }
            // 자기 자신을 원인으로 가리키는 예외가 있으면 무한 루프가 되므로 중단
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    /** 응답 본문을 MerchantResponseBody로 변환. 본문이 없거나 JSON이 아니면 null (상태 코드만으로 판단). */
    private MerchantResponseBody readBody(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            return response.bodyTo(MerchantResponseBody.class);
        } catch (Exception e) {
            return null;
        }
    }
}
