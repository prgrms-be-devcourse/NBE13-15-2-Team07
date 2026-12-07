package com.kdt.mock_pay.Account.dto;

import java.time.OffsetDateTime;

/**
 * 입금 결과 응답.
 *
 * @param fintechUseNum 입금된 통장 번호
 * @param amount        이번에 입금한 금액
 * @param balance       입금 직후 잔액
 * @param depositedAt   입금 시각 (+09:00 포함)
 */
public record DepositResponse(
        String fintechUseNum,
        long amount,
        long balance,
        OffsetDateTime depositedAt
) {
}
