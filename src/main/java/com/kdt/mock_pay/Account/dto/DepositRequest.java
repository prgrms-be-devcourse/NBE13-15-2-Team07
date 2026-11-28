package com.kdt.mock_pay.Account.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record DepositRequest(
        @NotNull(message = "입금액을 입력해 주세요")
        @Min(value = 1, message = "입금액은 1원 이상이어야합니다.")
        @Max(value = 10_000_000, message = "입금액은 한 번에 1000만 원까지입니다.")
        Long amount
) {
}
