package com.kdt.mock_pay.Client.dto;

import com.kdt.mock_pay.Payment.Entity.Payment;
import com.kdt.mock_pay.global.Util.DateTimes;

import java.time.OffsetDateTime;

public record ApprovedPaymentPayload(
        String transactionId,
        String fintechUseNum,
        int amount,
        String merchantName,
        String merchantCategoryCode,
        OffsetDateTime paidAt      // 승인 시각이 아니라 M2에서 정한 결제 시각
) {

    public static ApprovedPaymentPayload from(Payment payment) {
        return new ApprovedPaymentPayload(
                payment.getTransactionId(),
                payment.getAccount().getFintechUseNum(),
                payment.getAmount(),
                payment.getMerchantName(),
                payment.getMerchantCategoryCode(),
                DateTimes.toOffset(payment.getPaidAt())
        );
    }
}
