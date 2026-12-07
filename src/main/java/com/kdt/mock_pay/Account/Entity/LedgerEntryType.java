package com.kdt.mock_pay.Account.Entity;

/** 원장(Ledger)에 남는 거래 종류. */
public enum LedgerEntryType {
    DEPOSIT,  // 입금 (AccountService.deposit)
    PAYMENT,  // 결제 승인으로 인한 출금 (PaymentService.approve)
    REFUND    // 승인 취소로 인한 환불 (PaymentService.cancel)
}
