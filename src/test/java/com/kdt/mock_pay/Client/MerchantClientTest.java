package com.kdt.mock_pay.Client;

import com.kdt.mock_pay.Client.dto.ApprovedPaymentPayload;
import com.kdt.mock_pay.Client.dto.MerchantResponse;
import com.kdt.mock_pay.Payment.Entity.FailureReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

// 실제 서버 없이 MerchantClient가 보내는 요청과 응답 처리를 확인 (MockRestServiceServer)
class MerchantClientTest {

    private static final String BASE = "http://merchant.test";

    private MockRestServiceServer server;
    private MerchantClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(BASE)
                .defaultHeader("X-API-KEY", "test-key");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new MerchantClient(builder.build());
    }

    private ApprovedPaymentPayload payload() {
        return new ApprovedPaymentPayload("tx_20261203_ABCDEFGH", "123456789012345678901234",
                9_000, "김밥천국", "5812", "2026-12-03T12:30:00+09:00");
    }

    @Test
    @DisplayName("X1은 POST + JSON 본문 + X-API-KEY로 보내고 2xx는 성공으로 처리한다")
    void sendApproved() {
        server.expect(requestTo(BASE + "/api/external/payments"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-API-KEY", "test-key"))
                .andExpect(header("Content-Type", "application/json"))
                .andExpect(content().json("""
                        {"transactionId":"tx_20261203_ABCDEFGH","fintechUseNum":"123456789012345678901234",
                         "amount":9000,"merchantName":"김밥천국","merchantCategoryCode":"5812",
                         "paidAt":"2026-12-03T12:30:00+09:00"}
                        """))
                .andRespond(withSuccess("{\"result\":\"RECORDED\"}", MediaType.APPLICATION_JSON));

        MerchantResponse response = client.sendApproved(payload());

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.httpCode()).isEqualTo(200);
        assertThat(response.result()).isEqualTo("RECORDED");
        server.verify();
    }

    @Test
    @DisplayName("X1에 4xx가 오면 MERCHANT_REJECTED, 본문의 code를 result로 담는다")
    void sendApprovedRejected() {
        server.expect(requestTo(BASE + "/api/external/payments"))
                .andRespond(withStatus(BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"VALIDATION_ERROR\"}"));

        MerchantResponse response = client.sendApproved(payload());

        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_REJECTED);
        assertThat(response.httpCode()).isEqualTo(400);
        assertThat(response.result()).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    @DisplayName("X1에 5xx가 오면 MERCHANT_ERROR")
    void sendApprovedServerError() {
        server.expect(requestTo(BASE + "/api/external/payments")).andRespond(withServerError());

        MerchantResponse response = client.sendApproved(payload());

        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_ERROR);
        assertThat(response.httpCode()).isEqualTo(500);
    }

    @Test
    @DisplayName("X2는 경로에 거래 ID를 넣고 본문 없이 POST로 보낸다")
    void sendCanceled() {
        server.expect(requestTo(BASE + "/api/external/payments/tx_20261203_ABCDEFGH/cancel"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-API-KEY", "test-key"))
                .andExpect(content().string(""))
                .andRespond(withSuccess("{\"result\":\"CANCELED\"}", MediaType.APPLICATION_JSON));

        MerchantResponse response = client.sendCanceled("tx_20261203_ABCDEFGH");

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.result()).isEqualTo("CANCELED");
        server.verify();
    }

    @Test
    @DisplayName("응답 시간 초과(Read timed out)는 예외 없이 MERCHANT_TIMEOUT으로 돌려준다")
    void readTimeoutIsTimeout() {
        server.expect(requestTo(BASE + "/api/external/payments"))
                .andRespond(request -> { throw new SocketTimeoutException("Read timed out"); });

        MerchantResponse response = client.sendApproved(payload());

        assertThat(response.isTimeout()).isTrue();
        assertThat(response.httpCode()).isNull();
    }

    @Test
    @DisplayName("원인을 알 수 없는 입출력 오류는 요청이 닿았을 수 있으므로 MERCHANT_TIMEOUT으로 본다")
    void unknownIoFailureIsTimeout() {
        server.expect(requestTo(BASE + "/api/external/payments"))
                .andRespond(request -> { throw new IOException("Connection reset"); });

        assertThat(client.sendApproved(payload()).isTimeout()).isTrue();
    }

    @Test
    @DisplayName("연결 거부(ConnectException)는 MERCHANT_UNREACHABLE이고 타임아웃이 아니다")
    void connectionRefusedIsUnreachable() {
        server.expect(requestTo(BASE + "/api/external/payments"))
                .andRespond(request -> { throw new ConnectException("Connection refused"); });

        MerchantResponse response = client.sendApproved(payload());

        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_UNREACHABLE);
        assertThat(response.isTimeout()).isFalse();
        assertThat(response.httpCode()).isNull();
    }

    @Test
    @DisplayName("연결 시간 초과(Connect timed out)와 주소 못 찾음도 MERCHANT_UNREACHABLE이다")
    void connectTimeoutAndUnknownHostAreUnreachable() {
        server.expect(requestTo(BASE + "/api/external/payments"))
                .andRespond(request -> { throw new SocketTimeoutException("Connect timed out"); });
        server.expect(requestTo(BASE + "/api/external/payments/tx_20261203_ABCDEFGH/cancel"))
                .andRespond(request -> { throw new UnknownHostException("merchant.test"); });

        assertThat(client.sendApproved(payload()).failureReason()).isEqualTo(FailureReason.MERCHANT_UNREACHABLE);
        assertThat(client.sendCanceled("tx_20261203_ABCDEFGH").failureReason()).isEqualTo(FailureReason.MERCHANT_UNREACHABLE);
    }
}
