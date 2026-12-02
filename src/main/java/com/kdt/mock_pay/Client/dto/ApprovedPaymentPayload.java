package com.kdt.mock_pay.Client.dto;

import com.kdt.mock_pay.Payment.Entity.Payment;
import com.kdt.mock_pay.global.Util.DateTimes;

public record ApprovedPaymentPayload(
        String transactionId,
        String fintechUseNum,
        int amount,
        String merchantName,
        String merchantCategoryCode,
        String paidAt      // 결제 시각(승인 시각 아님). 우리 서버 X1이 OffsetDateTime으로 받으므로 "+09:00" 포함 ISO 문자열
) {

    public static ApprovedPaymentPayload from(Payment payment) {
        return new ApprovedPaymentPayload(
                payment.getTransactionId(),
                payment.getAccount().getFintechUseNum(),
                payment.getAmount(),
                payment.getMerchantName(),
                payment.getMerchantCategoryCode(),
                DateTimes.toOffset(payment.getPaidAt()).toString()   // 예: 2026-12-03T12:30+09:00
        );
    }
}
