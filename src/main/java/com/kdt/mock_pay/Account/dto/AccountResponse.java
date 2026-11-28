package com.kdt.mock_pay.Account.dto;

import com.kdt.mock_pay.Account.Entity.Account;
import com.kdt.mock_pay.global.Util.DateTimes;

import java.time.OffsetDateTime;

public record AccountResponse(
        String fintechUseNum,
        String ownerName,
        String bankName,

        long balance,

        OffsetDateTime createdAt
) {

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
