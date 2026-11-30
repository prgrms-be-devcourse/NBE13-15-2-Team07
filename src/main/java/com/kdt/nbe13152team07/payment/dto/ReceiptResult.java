package com.kdt.nbe13152team07.payment.dto;

public enum ReceiptResult {
    RECORDED,
    DUPLICATE,
    CANCELED,
    NOT_RECORDED,   // [추가: X2] 기록된 적 없는 거래의 취소 (승인 때 무시된 결제, 망취소). 200으로 응답
    IGNORED_NO_ACTIVE_CHALLENGE,
    IGNORED_NOT_LINKED,
    IGNORED_ALREADY_SETTLED
}