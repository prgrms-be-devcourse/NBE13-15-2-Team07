package com.kdt.mock_pay.Payment;

import com.kdt.mock_pay.Account.dto.DepositRequest;
import com.kdt.mock_pay.Payment.dto.PaymentResponse;
import com.kdt.mock_pay.global.Error.BusinessException;
import com.kdt.mock_pay.global.Error.ErrorCode;
import com.kdt.mock_pay.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 실제 MySQL에서 행 잠금(FOR UPDATE)과 트랜잭션 롤백·커밋 동작을 확인한다
class PaymentLockAndRollbackIntegrationTest extends IntegrationTestSupport {

    // 모든 작업이 동시에 출발하도록 맞춰서 실행하고, 결과(값 또는 예외)를 모아 돌려준다
    private List<Object> runConcurrently(List<Callable<Object>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (Callable<Object> task : tasks) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    return task.call();
                } catch (Throwable t) {
                    return t;
                }
            }));
        }
        ready.await();
        start.countDown();
        List<Object> results = new ArrayList<>();
        for (Future<Object> future : futures) {
            results.add(future.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return results;
    }

    private void slowMerchantOk() {
        // X1 응답이 느린 상황 : 첫 요청이 잠금을 쥔 동안 두 번째 요청이 끼어들려 한다
        when(merchantClient.sendApproved(any())).thenAnswer(invocation -> {
            Thread.sleep(300);
            return merchantOk("RECORDED");
        });
    }

    // ---------------- 행 잠금 ----------------

    @Test
    @DisplayName("같은 결제를 동시에 승인해도 한 번만 처리된다 (X1 1회, 잔액 1번 차감, 나머지는 409)")
    void concurrentApproveSamePayment() throws Exception {
        String account = openAccountWithBalance(50_000);
        String txId = createPayment(account, 9_000, seoul(2026, 12, 2, 12, 0, 0)).transactionId();
        slowMerchantOk();

        List<Object> results = runConcurrently(List.of(
                () -> paymentService.approve(txId),
                () -> paymentService.approve(txId),
                () -> paymentService.approve(txId)));

        List<Object> succeeded = results.stream().filter(r -> r instanceof PaymentResponse).toList();
        List<Object> conflicted = results.stream().filter(r -> r instanceof BusinessException).toList();
        assertThat(succeeded).hasSize(1);
        assertThat(conflicted).hasSize(2);
        conflicted.forEach(e ->
                assertThat(((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_PAYMENT_STATUS));

        verify(merchantClient, times(1)).sendApproved(any());              // 우리 서버로 X1은 1번만
        assertThat(balanceOf(account)).isEqualTo(41_000);                   // 9,000원 한 번만 차감
        assertThat(count("SELECT COUNT(*) FROM mock_ledger WHERE entry_type = 'PAYMENT'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM mock_delivery")).isEqualTo(1);
        assertThat(statusOf(txId)).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("같은 통장의 서로 다른 결제를 동시에 승인해도 잔액이 음수가 되지 않는다 (통장 행 잠금)")
    void concurrentApproveDifferentPaymentsSameAccount() throws Exception {
        String account = openAccountWithBalance(10_000);                    // 9,000원 결제 2건 → 1건만 가능
        String tx1 = createPayment(account, 9_000, seoul(2026, 12, 2, 12, 0, 0)).transactionId();
        String tx2 = createPayment(account, 9_000, seoul(2026, 12, 2, 12, 1, 0)).transactionId();
        slowMerchantOk();

        List<Object> results = runConcurrently(List.of(
                () -> paymentService.approve(tx1),
                () -> paymentService.approve(tx2)));

        List<String> statuses = results.stream()
                .map(r -> ((PaymentResponse) r).status().name())
                .sorted().toList();
        assertThat(statuses).containsExactly("APPROVED", "REJECTED");      // 한 건은 잔액 부족으로 자동 거절
        assertThat(balanceOf(account)).isEqualTo(1_000);
        verify(merchantClient, times(1)).sendApproved(any());              // 거절된 건은 X1을 보내지 않음
    }

    @Test
    @DisplayName("동시에 입금해도 잔액과 원장이 어긋나지 않는다")
    void concurrentDeposits() throws Exception {
        String account = openAccount();
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> accountService.deposit(account, new DepositRequest(1_000L)));
        }

        List<Object> results = runConcurrently(tasks);

        assertThat(results).noneMatch(r -> r instanceof Throwable);
        assertThat(balanceOf(account)).isEqualTo(8_000);
        assertThat(count("SELECT COUNT(*) FROM mock_ledger WHERE entry_type = 'DEPOSIT'")).isEqualTo(8);
        // 원장의 거래 직후 잔액이 1,000 ~ 8,000으로 겹침 없이 이어진다
        assertThat(count("SELECT COUNT(DISTINCT balance_after) FROM mock_ledger")).isEqualTo(8);
        assertThat(count("SELECT MAX(balance_after) FROM mock_ledger")).isEqualTo(8_000);
    }

    // ---------------- 트랜잭션 롤백 / 커밋 ----------------

    @Test
    @DisplayName("승인 중 DB 오류가 나면 전부 롤백된다 (결제 PENDING, 잔액·호출 기록 그대로)")
    void approveRollsBackOnDatabaseError() {
        String account = openAccountWithBalance(50_000);
        String txId = createPayment(account, 9_000, seoul(2026, 12, 2, 12, 0, 0)).transactionId();
        // 같은 결제의 PAYMENT 원장을 미리 넣어 두어, 승인 중 원장 저장이 UNIQUE 위반으로 실패하게 한다
        Long accountId = jdbc.queryForObject("SELECT id FROM mock_account WHERE fintech_use_num = ?", Long.class, account);
        Long paymentId = jdbc.queryForObject("SELECT id FROM mock_payment WHERE transaction_id = ?", Long.class, txId);
        jdbc.update("INSERT INTO mock_ledger (account_id, payment_id, entry_type, amount, balance_after, created_at) "
                + "VALUES (?, ?, 'PAYMENT', -9000, 41000, NOW())", accountId, paymentId);
        when(merchantClient.sendApproved(any())).thenReturn(merchantOk("RECORDED"));

        try {
            paymentService.approve(txId);
            throw new AssertionError("DB 오류가 나야 한다");
        } catch (RuntimeException expected) {
            assertThat(expected).isNotInstanceOf(BusinessException.class);
        }

        assertThat(statusOf(txId)).isEqualTo("PENDING");                    // 상태 변경이 롤백됨
        assertThat(balanceOf(account)).isEqualTo(50_000);                   // 잔액 차감이 롤백됨
        assertThat(count("SELECT COUNT(*) FROM mock_delivery")).isZero();   // 호출 기록도 롤백됨
        // 주의: X1은 이미 우리 서버로 나갔다. 외부 호출은 롤백되지 않는다 (TROUBLESHOOTING.md 6번)
        verify(merchantClient, times(1)).sendApproved(any());
    }

    @Test
    @DisplayName("취소(X2) 전달이 실패하면 502지만 호출 기록은 커밋되고 결제·잔액은 그대로다 (noRollbackFor)")
    void cancelFailureKeepsDeliveryLog() {
        String account = openAccountWithBalance(50_000);
        String txId = createPayment(account, 9_000, seoul(2026, 12, 2, 12, 0, 0)).transactionId();
        when(merchantClient.sendApproved(any())).thenReturn(merchantOk("RECORDED"));
        paymentService.approve(txId);                                       // 승인: 잔액 41,000
        when(merchantClient.sendCanceled(txId)).thenReturn(merchantError(500, "INTERNAL_SERVER_ERROR"));

        try {
            paymentService.cancel(txId);
            throw new AssertionError("502가 나야 한다");
        } catch (BusinessException e) {
            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CANCEL_NOT_DELIVERED);
        }

        assertThat(statusOf(txId)).isEqualTo("APPROVED");
        assertThat(balanceOf(account)).isEqualTo(41_000);
        assertThat(count("SELECT COUNT(*) FROM mock_ledger WHERE entry_type = 'REFUND'")).isZero();
        // 예외가 났는데도 실패한 호출 기록이 남아 있어야 한다 (롤백되었다면 0건)
        assertThat(count("SELECT COUNT(*) FROM mock_delivery WHERE event_type = 'CANCEL' AND status = 'FAILED'"))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("취소(X2) 성공 시 CANCELED·환불·REFUND 원장·호출 기록이 한 번에 커밋된다")
    void cancelSuccessCommitsEverything() {
        String account = openAccountWithBalance(50_000);
        String txId = createPayment(account, 9_000, seoul(2026, 12, 2, 12, 0, 0)).transactionId();
        when(merchantClient.sendApproved(any())).thenReturn(merchantOk("RECORDED"));
        when(merchantClient.sendCanceled(txId)).thenReturn(merchantOk("CANCELED"));
        paymentService.approve(txId);

        paymentService.cancel(txId);

        assertThat(statusOf(txId)).isEqualTo("CANCELED");
        assertThat(balanceOf(account)).isEqualTo(50_000);                   // 환불로 원래 잔액
        assertThat(count("SELECT COUNT(*) FROM mock_ledger WHERE entry_type = 'REFUND'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM mock_delivery WHERE event_type = 'CANCEL' AND status = 'SUCCESS'"))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("연결 실패(UNREACHABLE)는 망취소 없이 FAILED로 커밋되고 잔액은 그대로다")
    void unreachableIsCommittedWithoutNetCancel() {
        String account = openAccountWithBalance(50_000);
        String txId = createPayment(account, 9_000, seoul(2026, 12, 2, 12, 0, 0)).transactionId();
        when(merchantClient.sendApproved(any()))
                .thenReturn(com.kdt.mock_pay.Client.dto.MerchantResponse.unreachable());

        PaymentResponse response = paymentService.approve(txId);

        assertThat(response.status().name()).isEqualTo("FAILED");
        assertThat(response.failureReason().name()).isEqualTo("MERCHANT_UNREACHABLE");
        assertThat(balanceOf(account)).isEqualTo(50_000);
        verify(merchantClient, never()).sendCanceled(anyString());
        assertThat(count("SELECT COUNT(*) FROM mock_delivery WHERE error_type = 'MERCHANT_UNREACHABLE'")).isEqualTo(1);
    }

    @Test
    @DisplayName("타임아웃이면 FAILED와 망취소 호출 기록 2건(APPROVE 실패 + NET_CANCEL 성공)이 커밋된다")
    void timeoutCommitsBothDeliveryLogs() {
        String account = openAccountWithBalance(50_000);
        String txId = createPayment(account, 9_000, seoul(2026, 12, 2, 12, 0, 0)).transactionId();
        when(merchantClient.sendApproved(any()))
                .thenReturn(com.kdt.mock_pay.Client.dto.MerchantResponse.timeout());
        when(merchantClient.sendCanceled(txId)).thenReturn(merchantOk("NOT_RECORDED"));

        paymentService.approve(txId);

        assertThat(statusOf(txId)).isEqualTo("FAILED");
        assertThat(balanceOf(account)).isEqualTo(50_000);
        assertThat(count("SELECT COUNT(*) FROM mock_delivery")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM mock_delivery WHERE trigger_type = 'NET_CANCEL' AND status = 'SUCCESS'"))
                .isEqualTo(1);
    }
}
