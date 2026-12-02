package com.kdt.nbe13152team07.payment.dto;

import jakarta.validation.constraints.*;

import java.time.OffsetDateTime;

public record PaymentApprovedRequest( //mockPay로부터 들어오는 요청
        @NotBlank @Size(max = 64) String transactionId,
        @NotBlank @Pattern(regexp = "\\d{24}") String fintechUseNum,
        @Min(1) @Max(10_000_000) long amount,
        @NotBlank @Size(max = 100) String merchantName,
        @NotBlank @Pattern(regexp = "\\d{4}") String merchantCategoryCode,
        // 결제 시각 (승인 시각 아님). mock-pay가 "2026-12-03T12:30:00+09:00"처럼 시간대를 붙여 보냄
        // → LocalDateTime은 "+09:00"을 못 읽어서 400이 나므로 OffsetDateTime으로 받음
        @NotNull OffsetDateTime paidAt
) {
}
