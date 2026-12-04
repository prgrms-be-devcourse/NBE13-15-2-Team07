package com.kdt.mock_pay.Client;

import com.kdt.mock_pay.Client.dto.MerchantResponse;
import com.kdt.mock_pay.Client.dto.MerchantResponseBody;
import com.kdt.mock_pay.Payment.Entity.FailureReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// 우리 서버 응답(HTTP 코드) → 성공/실패 사유 분류
class MerchantResponseTest {

    @Test
    @DisplayName("2xx는 성공이고 본문의 result를 담는다")
    void success() {
        MerchantResponse response = MerchantResponse.of(200, new MerchantResponseBody("RECORDED", null));

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.failureReason()).isNull();
        assertThat(response.result()).isEqualTo("RECORDED");
        assertThat(response.httpCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("4xx는 MERCHANT_REJECTED이고 본문의 code를 담는다")
    void clientError() {
        MerchantResponse response = MerchantResponse.of(400, new MerchantResponseBody(null, "VALIDATION_ERROR"));

        assertThat(response.isSuccess()).isFalse();
        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_REJECTED);
        assertThat(response.result()).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    @DisplayName("5xx는 MERCHANT_ERROR다")
    void serverError() {
        MerchantResponse response = MerchantResponse.of(500, new MerchantResponseBody(null, "INTERNAL_SERVER_ERROR"));

        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_ERROR);
        assertThat(response.isTimeout()).isFalse();
    }

    @Test
    @DisplayName("본문이 없거나 읽지 못해도 result는 null이고 오류 없이 처리한다")
    void emptyBody() {
        assertThat(MerchantResponse.of(200, null).result()).isNull();
        assertThat(MerchantResponse.of(502, null).failureReason()).isEqualTo(FailureReason.MERCHANT_ERROR);
    }

    @Test
    @DisplayName("연결 실패는 HTTP 코드가 없고 MERCHANT_UNREACHABLE이며 타임아웃이 아니다")
    void unreachable() {
        MerchantResponse response = MerchantResponse.unreachable();

        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_UNREACHABLE);
        assertThat(response.isTimeout()).isFalse();
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.httpCode()).isNull();
    }

    @Test
    @DisplayName("타임아웃은 HTTP 코드가 없고 MERCHANT_TIMEOUT이다")
    void timeout() {
        MerchantResponse response = MerchantResponse.timeout();

        assertThat(response.isTimeout()).isTrue();
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.httpCode()).isNull();
    }
}
