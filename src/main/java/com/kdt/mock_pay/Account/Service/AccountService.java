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

/**
 * 통장 업무 로직 (개설·조회·입금).
 *
 * <p>흐름: AccountController → <b>AccountService</b> → AccountRepository / LedgerRepository → DB
 *
 * <p>{@code @Transactional} 덕분에 메서드 하나가 "전부 성공하거나 전부 취소"된다.
 * 예) 입금은 "잔액 증가 + 원장 기록"이 함께 저장되거나, 중간에 실패하면 둘 다 되돌려진다.
 */
@Service
@RequiredArgsConstructor
public class AccountService {

    /** 은행 이름을 입력하지 않았을 때 쓰는 기본값 */
    private static final String DEFAULT_BANK_NAME = "모의은행";

    private final AccountRepository accountRepository;
    private final LedgerRepository ledgerRepository;
    private final FintechUseNumGenerator fintechUseNumGenerator;
    private final Clock clock;

    /**
     * M1 : 통장 개설.
     * 은행 이름이 비어 있으면 기본값을 쓰고, 앞뒤 공백은 제거한 뒤 새 핀테크이용번호로 저장한다.
     */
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
    // 값을 바꾸지 않으므로 readOnly 트랜잭션 (잠금 없이 일반 조회)
    @Transactional(readOnly = true)
    public AccountResponse find(String fintechUseNum){
        Account account = accountRepository.findByFintechUseNum(fintechUseNum)
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        return AccountResponse.from(account);
    }

    /**
     * 입금 : 통장을 잠그고 잔액을 늘린 뒤 원장에 기록한다.
     * 행 잠금(FOR UPDATE)으로 조회해서, 같은 통장에 동시에 입금·결제가 들어와도 잔액이 꼬이지 않는다.
     */
    @Transactional
    public DepositResponse deposit(String fintechUseNum, DepositRequest request){

        // 1. 통장 잠금 조회 (없으면 404)
        Account account = accountRepository.findByFintechUseNumForUpdate(fintechUseNum).orElseThrow(()
                -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        LocalDateTime now = DateTimes.now(clock);

        // 2. 잔액 증가 (증가 후 잔액을 돌려받음)
        long balanceAfter = account.deposit(request.amount());

        // 3. 원장에 입금 기록 (이 거래 직후 잔액 포함)
        ledgerRepository.save(Ledger.deposit(account, request.amount(), balanceAfter, now));

        return new DepositResponse(account.getFintechUseNum(), request.amount(), balanceAfter, DateTimes.toOffset(now));
    }
}
