package com.kdt.mock_pay.Client.dto;

import com.kdt.mock_pay.Payment.Entity.Payment;
import com.kdt.mock_pay.global.Util.DateTimes;

/**
 * X1(승인 결제 전송) 때 우리 서버로 보내는 요청 본문(JSON).
 * PaymentService.approve()에서 {@link #from(Payment)}으로 만들어 MerchantClient.sendApproved()에 넘긴다.
 */
public record ApprovedPaymentPayload(
        String transactionId,
        String fintechUseNum,
        int amount,
        String merchantName,
        String merchantCategoryCode,
        String paidAt      // 결제 시각(승인 시각 아님). 우리 서버 X1이 OffsetDateTime으로 받으므로 "+09:00" 포함 ISO 문자열
) {

    /** Payment 엔티티에서 전송에 필요한 값만 꺼내 만든다. */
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
