package com.kdt.mock_pay.Client.dto;

import com.kdt.mock_pay.Payment.Entity.FailureReason;

/**
 * 우리 서버 호출 결과를 한 가지 모양으로 정리한 객체. MerchantClient의 반환값이다.
 *
 * <p>호출 결과는 다섯 가지로 나뉘고, 서비스는 이 값을 보고 다음 동작을 정한다:
 * <pre>
 *  결과                 httpCode  failureReason          서비스의 처리
 *  2xx 성공             200 등    null                   승인/취소 반영
 *  4xx (우리가 거절)    4xx       MERCHANT_REJECTED      FAILED (망취소 불필요)
 *  5xx (우리 서버 오류) 5xx       MERCHANT_ERROR         FAILED (망취소 불필요)
 *  타임아웃             null      MERCHANT_TIMEOUT       FAILED + 망취소(X2) 전송
 *  연결 실패            null      MERCHANT_UNREACHABLE   FAILED (요청이 안 닿았으니 망취소 불필요)
 * </pre>
 */
public record MerchantResponse(
        Integer httpCode,              // 타임아웃이면 null
        String result,                 // 응답의 result 또는 code
        FailureReason failureReason    // 성공이면 null
) {

    /** HTTP 응답을 받은 경우 : 상태 코드로 성공/실패 종류를 가른다. */
    public static MerchantResponse of(int httpCode, MerchantResponseBody body) {
        // 본문의 result(2xx)가 있으면 그 값, 없으면 code(4xx·5xx)를 사용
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

    /** 응답 시간 초과 : 우리 서버가 요청을 받았는지 모른다. */
    public static MerchantResponse timeout() {
        return new MerchantResponse(null, null, FailureReason.MERCHANT_TIMEOUT);
    }

    // 연결 자체가 실패 : 요청이 우리 서버에 닿지 못했으므로 망취소가 필요 없다
    public static MerchantResponse unreachable() {
        return new MerchantResponse(null, null, FailureReason.MERCHANT_UNREACHABLE);
    }

    // 우리 서버에서 HTTP 응답을 받았는가 (타임아웃·연결 실패는 false)
    public boolean hasResponse() {
        return httpCode != null;
    }

    /** 2xx 성공인가 (실패 사유가 없으면 성공) */
    public boolean isSuccess() {
        return failureReason == null;
    }

    /** 타임아웃인가 (망취소 대상 여부를 판단할 때 사용) */
    public boolean isTimeout() {
        return failureReason == FailureReason.MERCHANT_TIMEOUT;
    }
}
