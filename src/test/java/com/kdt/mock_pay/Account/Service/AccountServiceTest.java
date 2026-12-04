package com.kdt.mock_pay.Account.Service;

import com.kdt.mock_pay.Account.Entity.Account;
import com.kdt.mock_pay.Account.Repository.AccountRepository;
import com.kdt.mock_pay.Account.Repository.LedgerRepository;
import com.kdt.mock_pay.Account.dto.AccountResponse;
import com.kdt.mock_pay.global.Error.BusinessException;
import com.kdt.mock_pay.global.Error.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

/** M8 통장 조회 단위 테스트 (스프링·DB 없이) */
@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    private static final String FINTECH = "123456789012345678901234";
    private static final String UNKNOWN = "999999999999999999999999";

    @Mock AccountRepository accountRepository;
    @Mock LedgerRepository ledgerRepository;
    @Mock FintechUseNumGenerator fintechUseNumGenerator;

    private AccountService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-04T03:00:00Z"), ZoneId.of("Asia/Seoul"));
        service = new AccountService(accountRepository, ledgerRepository, fintechUseNumGenerator, clock);
    }

    @Test
    @DisplayName("있는 통장이면 번호·예금주·은행·잔액을 돌려준다")
    void findReturnsAccount() {
        Account account = Account.open(FINTECH, "Tester", "MockBank", LocalDateTime.of(2026, 12, 4, 10, 0));
        given(accountRepository.findByFintechUseNum(FINTECH)).willReturn(Optional.of(account));

        AccountResponse res = service.find(FINTECH);

        assertThat(res.fintechUseNum()).isEqualTo(FINTECH);
        assertThat(res.ownerName()).isEqualTo("Tester");
        assertThat(res.bankName()).isEqualTo("MockBank");
        assertThat(res.balance()).isZero();
    }

    @Test
    @DisplayName("없는 번호면 404 ACCOUNT_NOT_FOUND")
    void findUnknownThrowsNotFound() {
        given(accountRepository.findByFintechUseNum(UNKNOWN)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.find(UNKNOWN))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_NOT_FOUND);
    }
}
