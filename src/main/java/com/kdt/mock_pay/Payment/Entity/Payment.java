package com.kdt.mock_pay.Payment.Entity;

import com.kdt.mock_pay.Account.Entity.Account;
import com.kdt.mock_pay.global.Error.BusinessException;
import com.kdt.mock_pay.global.Error.ErrorCode;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 결제 엔티티 (테이블 {@code mock_payment}).
 *
 * <p>결제 한 건의 정보와 "현재 상태"를 들고 있다. 상태를 바꾸는 메서드(approve·fail·reject·cancel)는
 * 바꾸기 전에 현재 상태를 확인해서, 허용되지 않은 전이(예: 이미 거절된 결제 승인)는
 * 409 INVALID_PAYMENT_STATUS 예외로 막는다. 즉 상태 규칙을 엔티티가 스스로 지킨다.
 *
 * <p>상태 전이는 {@link PaymentStatus} 주석 참고. 서비스(PaymentService)가 호출 순서를 조율한다.
 */
@Entity
@Table(name = "mock_payment")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // JPA 전용 기본 생성자 (외부에서는 create()로만 생성)
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 거래 ID (tx_yyyyMMdd_XXXXXXXX). 외부(API·우리 서버)에서 결제를 가리키는 값이라 중복 불가 */
    @Column(nullable = false, length = 64, unique = true)
    private String transactionId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @Column(nullable = false)
    private int amount;

    @Column(nullable = false, length = 100)
    private String merchantName;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 4)
    private String merchantCategoryCode;

    /** 결제가 일어난 시각 (요청에서 받은 값. 승인 시각과 다름) */
    @Column(nullable = false)
    private LocalDateTime paidAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private PaymentStatus status;

    /** REJECTED일 때만 값이 있음 */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 30)
    private RejectReason rejectReason;

    /** FAILED일 때만 값이 있음 */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 30)
    private FailureReason failureReason;

    // 상태별 시각 : 해당 상태가 되었을 때만 채워진다
    private LocalDateTime approvedAt;
    private LocalDateTime rejectedAt;
    private LocalDateTime canceledAt;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    private Payment(Account account, String transactionId, int amount, String merchantName,
                    String merchantCategoryCode, LocalDateTime paidAt, LocalDateTime now) {
        this.account = account;
        this.transactionId = transactionId;
        this.amount = amount;
        this.merchantName = merchantName;
        this.merchantCategoryCode = merchantCategoryCode;
        this.paidAt = paidAt;
        this.status = PaymentStatus.PENDING;
        this.createdAt = now;
        this.updatedAt = now;
    }

    // M2 : 결제는 항상 PENDING으로 시작
    public static Payment create(Account account, String transactionId, int amount, String merchantName,
                                 String merchantCategoryCode, LocalDateTime paidAt, LocalDateTime now) {
        return new Payment(account, transactionId, amount, merchantName, merchantCategoryCode, paidAt, now);
    }

    // M3 : 우리 서버(X1)가 2xx를 줬을 때
    public void approve(LocalDateTime now) {
        requireStatus(PaymentStatus.PENDING);
        this.status = PaymentStatus.APPROVED;
        this.approvedAt = now;
        this.updatedAt = now;
    }

    // M3 : X1이 실패(타임아웃·4xx·5xx)했을 때, 재시도 없음
    public void fail(FailureReason reason, LocalDateTime now) {
        requireStatus(PaymentStatus.PENDING);
        this.status = PaymentStatus.FAILED;
        this.failureReason = reason;
        this.updatedAt = now;
    }

    // M4 직접 거절, 또는 M3에서 잔액 부족
    public void reject(RejectReason reason, LocalDateTime now) {
        requireStatus(PaymentStatus.PENDING);
        this.status = PaymentStatus.REJECTED;
        this.rejectReason = reason;
        this.rejectedAt = now;
        this.updatedAt = now;
    }

    // M5 : 우리 서버(X2)가 2xx를 줬을 때만
    public void cancel(LocalDateTime now) {
        requireStatus(PaymentStatus.APPROVED);
        this.status = PaymentStatus.CANCELED;
        this.canceledAt = now;
        this.updatedAt = now;
    }

    // 지금 상태가 기대한 상태가 아니면 409 INVALID_PAYMENT_STATUS
    private void requireStatus(PaymentStatus expected) {
        if (this.status != expected) {
            throw new BusinessException(ErrorCode.INVALID_PAYMENT_STATUS);
        }
    }

    /** 승인 대기 상태인가 (승인·거절 가능 여부 확인용) */
    public boolean isPending() {
        return this.status == PaymentStatus.PENDING;
    }

    /** 승인 완료 상태인가 (취소 가능 여부 확인용) */
    public boolean isApproved() { return this.status == PaymentStatus.APPROVED; }
}
