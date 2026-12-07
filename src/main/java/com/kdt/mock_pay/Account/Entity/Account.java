package com.kdt.mock_pay.Account.Entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 모의 통장 엔티티 (테이블 {@code mock_account}).
 *
 * <p>잔액({@code balance})을 들고 있고, 입금·출금 규칙(0원 이하 금지, 잔액 부족 금지)을 스스로 지킨다.
 * 잔액은 결제 승인·취소·입금에서 바뀌므로, 서비스는 이 엔티티를 가져올 때
 * {@code AccountRepository}의 행 잠금(FOR UPDATE) 조회를 써서 동시 요청이 겹치지 않게 한다.
 *
 * <p>연관: Payment(결제, N:1로 이 통장을 참조), Ledger(잔액 변동 이력)
 */
@Entity
@Table(name = "mock_account")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // JPA 전용 기본 생성자 (외부에서는 open()으로만 생성)
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 핀테크이용번호 : 외부에 공개되는 통장 식별 번호 (숫자 24자리, 중복 불가) */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 24, unique = true)
    private String fintechUseNum;

    @Column(nullable = false, length = 30)
    private String ownerName;

    @Column(nullable = false, length = 30)
    private String bankName;

    /** 현재 잔액(원) */
    @Column(nullable = false)
    private long balance;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private AccountStatus status;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private Account(String fintechUseNum, String ownerName, String bankName, LocalDateTime now){
        this.fintechUseNum = fintechUseNum;
        this.ownerName = ownerName;
        this.bankName = bankName;
        this.balance = 0;                    // 새 통장은 잔액 0원
        this.status = AccountStatus.ACTIVE;  // 새 통장은 사용 중 상태
        this.createdAt = now;
    }

    /** M1 : 새 통장 개설 (잔액 0원, ACTIVE로 시작) */
    public static Account open(String fintechUseNum, String ownerName, String bankName, LocalDateTime now){
        return new Account(fintechUseNum, ownerName, bankName, now);
    }

    /** 이 금액을 결제할 잔액이 되는지 확인 (승인 전에 잔액 부족 여부를 판단할 때 사용) */
    public boolean canPay(long amount){
        return balance >= amount;
    }

    /** 입금·환불 : 잔액을 늘리고 늘어난 뒤의 잔액을 반환 (원장의 balanceAfter에 기록됨) */
    public long deposit(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("입금액이 0보다 커야합니다.");
        }
        balance += amount;
        return balance;
    }

    // 결제 승인 : 잔액 차감 후 남은 잔액 반환
    public long withdraw(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("출금액이 0보다 커야합니다.");
        }
        if (balance < amount) {
            throw new IllegalStateException("잔액 부족");
        }
        balance -= amount;
        return balance;
    }
}
