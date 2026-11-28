package com.kdt.mock_pay.Account.dto;

import java.time.OffsetDateTime;

public record DepositResponse(
        String fintechUseNum,
        long amount,
        long balance,
        OffsetDateTime depositedAt
) {
}
