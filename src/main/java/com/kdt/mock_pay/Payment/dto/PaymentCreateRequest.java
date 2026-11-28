package com.kdt.mock_pay.Payment.dto;

import jakarta.validation.constraints.*;

import java.time.OffsetDateTime;

public record PaymentCreateRequest(

        @NotNull(message = "결제 금액을 입력해 주세요.")
        @Min(value = 1, message = "결제 금액은 1원 이상이어야 합니다.")
        @Max(value = 10_000_000, message = "결제 금액은 1,000만 원 이하여야 합니다.")
        Integer amount,

        @NotBlank(message = "가맹점명을 입력해 주세요.")
        @Size(max = 100, message = "가맹점명은 100자 이하로 입력해 주세요.")
        String merchantName,

        @NotBlank(message = "업종코드를 입력해 주세요.")
        @Pattern(regexp = "\\d{4}", message = "업종코드는 숫자 4자리입니다.")
        String merchantCategoryCode,

        // 과거·미래 모두 허용 (기간 판단은 우리 서버가 함)
        @NotNull(message = "결제 시각을 입력해 주세요.")
        OffsetDateTime paidAt
) {
}
