package com.kdt.mock_pay.Account.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 입금 요청 본문. 1원 이상 ~ 1회 최대 1,000만 원까지 허용한다.
 * (Long 래퍼 타입을 써야 값이 아예 없는 경우를 {@code @NotNull}로 잡아낼 수 있다)
 */
public record DepositRequest(
        @NotNull(message = "입금액을 입력해 주세요")
        @Min(value = 1, message = "입금액은 1원 이상이어야합니다.")
        @Max(value = 10_000_000, message = "입금액은 한 번에 1000만 원까지입니다.")
        Long amount
) {
}
