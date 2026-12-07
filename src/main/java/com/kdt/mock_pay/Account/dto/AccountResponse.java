package com.kdt.mock_pay.Account.dto;

import com.kdt.mock_pay.Account.Entity.Account;
import com.kdt.mock_pay.global.Util.DateTimes;

import java.time.OffsetDateTime;

/**
 * 통장 응답 (개설 M1, 조회 M8 공통).
 * 엔티티를 그대로 내보내지 않고, 응답에 필요한 값만 골라 담는다. 시각은 "+09:00" 포함 형식으로 변환.
 */
public record AccountResponse(
        String fintechUseNum,
        String ownerName,
        String bankName,

        long balance,

        OffsetDateTime createdAt
) {

    /** Account 엔티티 → 응답 DTO 변환 */
    public static AccountResponse from(Account account){
        return new AccountResponse(
                account.getFintechUseNum(),
                account.getOwnerName(),
                account.getBankName(),
                account.getBalance(),
                DateTimes.toOffset(account.getCreatedAt())
        );
    }

}
