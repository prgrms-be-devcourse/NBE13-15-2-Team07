package com.kdt.mock_pay.Account.Service;

import com.kdt.mock_pay.Account.Entity.Account;
import com.kdt.mock_pay.Account.Entity.Ledger;
import com.kdt.mock_pay.Account.Repository.AccountRepository;
import com.kdt.mock_pay.Account.Repository.LedgerRepository;
import com.kdt.mock_pay.Account.dto.AccountCreateRequest;
import com.kdt.mock_pay.Account.dto.AccountResponse;
import com.kdt.mock_pay.Account.dto.DepositRequest;
import com.kdt.mock_pay.Account.dto.DepositResponse;
import com.kdt.mock_pay.global.Error.BusinessException;
import com.kdt.mock_pay.global.Error.ErrorCode;
import com.kdt.mock_pay.global.Util.DateTimes;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AccountService {

    private static final String DEFAULT_BANK_NAME = "모의은행";

    private final AccountRepository accountRepository;
    private final LedgerRepository ledgerRepository;
    private final FintechUseNumGenerator fintechUseNumGenerator;
    private final Clock clock;

    @Transactional
    public AccountResponse open(AccountCreateRequest request){
        String bankName = StringUtils.hasText(request.bankname()) ? request.bankname().strip() : DEFAULT_BANK_NAME;

        Account account = Account.open(
                fintechUseNumGenerator.generate(),
                request.ownerName().strip(),
                bankName,
                DateTimes.now(clock)
        );

        accountRepository.save(account);

        return AccountResponse.from(account);
    }

    // M8 : 통장 조회 (없으면 404). 팀 서버가 통장 연결 때 "이 번호의 통장이 있는지" 확인하는 데 쓴다.
    @Transactional(readOnly = true)
    public AccountResponse find(String fintechUseNum){
        Account account = accountRepository.findByFintechUseNum(fintechUseNum)
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        return AccountResponse.from(account);
    }

    @Transactional
    public DepositResponse deposit(String fintechUseNum, DepositRequest request){

        Account account = accountRepository.findByFintechUseNumForUpdate(fintechUseNum).orElseThrow(()
                -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        LocalDateTime now = DateTimes.now(clock);

        long balanceAfter = account.deposit(request.amount());

        ledgerRepository.save(Ledger.deposit(account, request.amount(), balanceAfter, now));

        return new DepositResponse(account.getFintechUseNum(), request.amount(), balanceAfter, DateTimes.toOffset(now));
    }
}
