package com.kdt.mock_pay.Payment.dto;

import com.kdt.mock_pay.Payment.Entity.FailureReason;
import com.kdt.mock_pay.Payment.Entity.Payment;
import com.kdt.mock_pay.Payment.Entity.PaymentStatus;
import com.kdt.mock_pay.Payment.Entity.RejectReason;
import com.kdt.mock_pay.global.Util.DateTimes;

import java.time.OffsetDateTime;

/**
 * 결제 응답 (생성·승인·거절·취소·내역 조회 공통).
 * 클라이언트는 {@code status}로 결과를 판단하고, REJECTED면 rejectReason, FAILED면 failureReason으로 이유를 확인한다.
 */
public record PaymentResponse(
        String transactionId,
        String fintechUseNum,
        int amount,
        String merchantName,
        String merchantCategoryCode,
        OffsetDateTime paidAt,
        PaymentStatus status,
        RejectReason rejectReason,   // REJECTED일 때만 값 있음
        FailureReason failureReason  // FAILED일 때만 값 있음
) {

    /** Payment 엔티티 → 응답 DTO 변환 (시각은 +09:00 포함 형식으로) */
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
