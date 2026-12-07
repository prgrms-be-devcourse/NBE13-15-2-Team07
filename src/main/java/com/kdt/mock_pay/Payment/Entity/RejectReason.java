package com.kdt.mock_pay.Payment.Entity;

/** 결제가 REJECTED가 된 이유. */
public enum RejectReason {
    INSUFFICIENT_BALANCE,  // 승인 시도 때 잔액이 부족해서 자동 거절
    MANUAL                 // 사용자가 거절 API(M4)로 직접 거절
}
