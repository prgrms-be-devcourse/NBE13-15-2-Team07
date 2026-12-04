package com.kdt.mock_pay.Account.Entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 통장 잔액 규칙 (DB 없이 엔티티만 테스트)
class AccountTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 3, 12, 0, 0);

    private Account newAccount() {
        return Account.open("123456789012345678901234", "용선", "모의은행", NOW);
    }

    @Test
    @DisplayName("새 통장은 잔액 0, ACTIVE 상태다")
    void open() {
        Account account = newAccount();

        assertThat(account.getBalance()).isZero();
        assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    @DisplayName("입금하면 잔액이 늘고 입금 후 잔액을 돌려준다")
    void deposit() {
        Account account = newAccount();

        assertThat(account.deposit(50_000)).isEqualTo(50_000);
        assertThat(account.deposit(10_000)).isEqualTo(60_000);
        assertThat(account.getBalance()).isEqualTo(60_000);
    }

    @Test
    @DisplayName("0원 이하 입금은 거부한다")
    void depositNonPositive() {
        Account account = newAccount();

        assertThatThrownBy(() -> account.deposit(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> account.deposit(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("출금하면 잔액이 줄고 남은 잔액을 돌려준다")
    void withdraw() {
        Account account = newAccount();
        account.deposit(10_000);

        assertThat(account.withdraw(9_000)).isEqualTo(1_000);
    }

    @Test
    @DisplayName("잔액보다 큰 출금은 거부한다")
    void withdrawOverBalance() {
        Account account = newAccount();
        account.deposit(1_000);

        assertThatThrownBy(() -> account.withdraw(1_001)).isInstanceOf(IllegalStateException.class);
        assertThat(account.getBalance()).isEqualTo(1_000);
    }

    @Test
    @DisplayName("canPay는 잔액이 금액 이상일 때만 true (경계값 포함)")
    void canPay() {
        Account account = newAccount();
        account.deposit(9_000);

        assertThat(account.canPay(9_000)).isTrue();
        assertThat(account.canPay(9_001)).isFalse();
    }
}
