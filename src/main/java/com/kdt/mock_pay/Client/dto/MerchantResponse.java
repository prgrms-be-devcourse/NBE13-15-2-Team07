package com.kdt.mock_pay.Client.dto;

import com.kdt.mock_pay.Payment.Entity.FailureReason;

public record MerchantResponse(
        Integer httpCode,              // 타임아웃이면 null
        String result,                 // 응답의 result 또는 code
        FailureReason failureReason    // 성공이면 null
) {

    public static MerchantResponse of(int httpCode, MerchantResponseBody body) {
        String result = (body == null) ? null
                : (body.result() != null ? body.result() : body.code());

        FailureReason reason;
        if (httpCode >= 200 && httpCode < 300) {
            reason = null;                              // 성공
        } else if (httpCode >= 400 && httpCode < 500) {
            reason = FailureReason.MERCHANT_REJECTED;   // 4xx
        } else {
            reason = FailureReason.MERCHANT_ERROR;      // 5xx 등
        }
        return new MerchantResponse(httpCode, result, reason);
    }

    public static MerchantResponse timeout() {
        return new MerchantResponse(null, null, FailureReason.MERCHANT_TIMEOUT);
    }

    public boolean isSuccess() {
        return failureReason == null;
    }

    public boolean isTimeout() {
        return failureReason == FailureReason.MERCHANT_TIMEOUT;
    }
}
