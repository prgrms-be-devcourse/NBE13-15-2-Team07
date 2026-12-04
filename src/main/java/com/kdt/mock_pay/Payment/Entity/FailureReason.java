package com.kdt.mock_pay.Payment.Entity;

public enum FailureReason {
    MERCHANT_TIMEOUT,       // 응답 시간 초과 : 요청이 우리 서버에 닿았는지 알 수 없음 (망취소 대상)
    MERCHANT_UNREACHABLE,   // 연결 실패 : 요청이 우리 서버에 닿지 못함 (망취소 불필요)
    MERCHANT_REJECTED,
    MERCHANT_ERROR
}
