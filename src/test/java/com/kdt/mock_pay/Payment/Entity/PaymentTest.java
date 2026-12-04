package com.kdt.mock_pay.Payment.Entity;

import com.kdt.mock_pay.Account.Entity.Account;
import com.kdt.mock_pay.global.Error.BusinessException;
import com.kdt.mock_pay.global.Error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 결제 상태 전이 규칙 (DB 없이 엔티티만 테스트)
class PaymentTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 3, 12, 30, 0);

    private Payment newPayment() {
        Account account = Account.open("123456789012345678901234", "용선", "모의은행", NOW);
        return Payment.create(account, "tx_20261203_ABCDEFGH", 9_000, "김밥천국", "5812", NOW, NOW);
    }

    private void assertInvalidStatus(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_PAYMENT_STATUS);
    }

    @Test
    @DisplayName("결제는 항상 PENDING으로 시작한다")
    void startsAsPending() {
        Payment payment = newPayment();

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(payment.isPending()).isTrue();
        assertThat(payment.isApproved()).isFalse();
    }

    @Test
    @DisplayName("PENDING → APPROVED 승인 시각이 기록된다")
    void approve() {
        Payment payment = newPayment();
        LocalDateTime later = NOW.plusSeconds(3);

        payment.approve(later);

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.APPROVED);
        assertThat(payment.getApprovedAt()).isEqualTo(later);
    }

    @Test
    @DisplayName("PENDING → REJECTED 사유와 거절 시각이 기록된다")
    void reject() {
        Payment payment = newPayment();

        payment.reject(RejectReason.MANUAL, NOW.plusSeconds(1));

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REJECTED);
        assertThat(payment.getRejectReason()).isEqualTo(RejectReason.MANUAL);
        assertThat(payment.getRejectedAt()).isEqualTo(NOW.plusSeconds(1));
    }

    @Test
    @DisplayName("PENDING → FAILED 실패 사유가 기록된다")
    void fail() {
        Payment payment = newPayment();

        payment.fail(FailureReason.MERCHANT_TIMEOUT, NOW.plusSeconds(5));

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(payment.getFailureReason()).isEqualTo(FailureReason.MERCHANT_TIMEOUT);
    }

    @Test
    @DisplayName("APPROVED → CANCELED 취소 시각이 기록된다")
    void cancel() {
        Payment payment = newPayment();
        payment.approve(NOW);

        payment.cancel(NOW.plusMinutes(1));

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CANCELED);
        assertThat(payment.getCanceledAt()).isEqualTo(NOW.plusMinutes(1));
    }

    @Test
    @DisplayName("이미 승인된 결제는 다시 승인·거절·실패 처리할 수 없다 (409)")
    void approvedCannotBeProcessedAgain() {
        Payment payment = newPayment();
        payment.approve(NOW);

        assertInvalidStatus(() -> payment.approve(NOW));
        assertInvalidStatus(() -> payment.reject(RejectReason.MANUAL, NOW));
        assertInvalidStatus(() -> payment.fail(FailureReason.MERCHANT_ERROR, NOW));
    }

    @Test
    @DisplayName("PENDING 결제는 취소할 수 없다 (409)")
    void pendingCannotBeCanceled() {
        assertInvalidStatus(() -> newPayment().cancel(NOW));
    }

    @Test
    @DisplayName("이미 취소된 결제는 다시 취소할 수 없다 (409)")
    void canceledCannotBeCanceledAgain() {
        Payment payment = newPayment();
        payment.approve(NOW);
        payment.cancel(NOW);

        assertInvalidStatus(() -> payment.cancel(NOW));
    }

    @Test
    @DisplayName("거절·실패한 결제는 승인할 수 없다 (409)")
    void rejectedOrFailedCannotBeApproved() {
        Payment rejected = newPayment();
        rejected.reject(RejectReason.INSUFFICIENT_BALANCE, NOW);
        Payment failed = newPayment();
        failed.fail(FailureReason.MERCHANT_REJECTED, NOW);

        assertInvalidStatus(() -> rejected.approve(NOW));
        assertInvalidStatus(() -> failed.approve(NOW));
    }
}
