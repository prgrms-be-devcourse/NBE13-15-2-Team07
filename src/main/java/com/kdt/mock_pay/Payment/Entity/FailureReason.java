package com.kdt.mock_pay.Payment.Entity;

/**
 * 우리 서버 호출(X1·X2)이 실패한 이유.
 * Payment(결제 FAILED 사유)와 Delivery(호출 기록의 errorType)에 저장되며,
 * MerchantResponse가 호출 결과를 보고 이 값을 정한다.
 */
public enum FailureReason {
    MERCHANT_TIMEOUT,       // 응답 시간 초과 : 요청이 우리 서버에 닿았는지 알 수 없음 (망취소 대상)
    MERCHANT_UNREACHABLE,   // 연결 실패 : 요청이 우리 서버에 닿지 못함 (망취소 불필요)
    MERCHANT_REJECTED,      // 우리 서버가 4xx로 거절
    MERCHANT_ERROR          // 우리 서버가 5xx 등 오류 응답
}
