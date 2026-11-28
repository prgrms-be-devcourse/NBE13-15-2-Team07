package com.kdt.mock_pay.Payment.dto;

import com.kdt.mock_pay.Payment.Entity.FailureReason;
import com.kdt.mock_pay.Payment.Entity.Payment;
import com.kdt.mock_pay.Payment.Entity.PaymentStatus;
import com.kdt.mock_pay.Payment.Entity.RejectReason;
import com.kdt.mock_pay.global.Util.DateTimes;

import java.time.OffsetDateTime;

public record PaymentResponse(
        String transactionId,
        String fintechUseNum,
        int amount,
        String merchantName,
        String merchantCategoryCode,
        OffsetDateTime paidAt,
        PaymentStatus status,
        RejectReason rejectReason,
        FailureReason failureReason
) {

    public static PaymentResponse from(Payment payment) {
        return new PaymentResponse(
                payment.getTransactionId(),
                payment.getAccount().getFintechUseNum(),
                payment.getAmount(),
                payment.getMerchantName(),
                payment.getMerchantCategoryCode(),
                DateTimes.toOffset(payment.getPaidAt()),
                payment.getStatus(),
                payment.getRejectReason(),
                payment.getFailureReason()
        );
    }
}
