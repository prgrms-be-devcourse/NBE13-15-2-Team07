package com.kdt.mock_pay.Account.Entity;

import com.kdt.mock_pay.Payment.Entity.Payment;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 원장(거래 장부) 엔티티 (테이블 {@code mock_ledger}).
 *
 * <p>통장 잔액이 바뀔 때마다 "얼마가 변했고, 그 직후 잔액이 얼마인지"를 한 줄씩 남긴다.
 * 잔액만 저장하면 왜 그 금액이 됐는지 알 수 없으므로, 이력으로 추적할 수 있게 한다.
 *
 * <p>누가 만드는가 (정적 팩토리 메서드):
 * <ul>
 *   <li>{@link #deposit} : AccountService.deposit (입금)</li>
 *   <li>{@link #payment} : PaymentService.approve (승인 → 출금)</li>
 *   <li>{@link #refund}  : PaymentService.cancel (취소 → 환불)</li>
 * </ul>
 */
@Entity
@Table(name = "mock_ledger")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Ledger {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    // 입금(DEPOSIT)은 결제가 없으므로 null
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_id")
    private Payment payment;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private LedgerEntryType entryType;

    @Column(nullable = false)
    private long amount;          // 입금·환불은 +, 출금은 -

    @Column(nullable = false)
    private long balanceAfter;    // 이 거래 직후 잔액

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private Ledger(Account account, Payment payment, LedgerEntryType entryType,
                   long amount, long balanceAfter, LocalDateTime now) {
        this.account = account;
        this.payment = payment;
        this.entryType = entryType;
        this.amount = amount;
        this.balanceAfter = balanceAfter;
        this.createdAt = now;
    }

    /** 입금 기록 (결제와 무관하므로 payment는 null) */
    public static Ledger deposit(Account account, long amount, long balanceAfter, LocalDateTime now) {
        return new Ledger(account, null, LedgerEntryType.DEPOSIT, amount, balanceAfter, now);
    }

    // 출금은 음수로 기록
    public static Ledger payment(Payment payment, long balanceAfter, LocalDateTime now) {
        return new Ledger(payment.getAccount(), payment, LedgerEntryType.PAYMENT,
                -payment.getAmount(), balanceAfter, now);
    }

    /** 환불 기록 : 승인 취소로 돌려받은 금액이라 양수로 기록 */
    public static Ledger refund(Payment payment, long balanceAfter, LocalDateTime now) {
        return new Ledger(payment.getAccount(), payment, LedgerEntryType.REFUND,
                payment.getAmount(), balanceAfter, now);
    }
}
