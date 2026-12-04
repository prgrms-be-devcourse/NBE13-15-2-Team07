package com.kdt.mock_pay.Payment;

import com.kdt.mock_pay.Payment.dto.PaymentResponse;
import com.kdt.mock_pay.global.Util.PageResponse;
import com.kdt.mock_pay.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 실제 MySQL에서 M6 결제 내역 SQL(findHistory)과 DB 제약을 확인한다
class PaymentHistoryIntegrationTest extends IntegrationTestSupport {

    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    private static final LocalDate TO = LocalDate.of(2026, 12, 3);

    private List<Integer> amounts(PageResponse<PaymentResponse> page) {
        return page.content().stream().map(PaymentResponse::amount).toList();
    }

    @Test
    @DisplayName("조회 범위는 from 00:00 이상, (to+1일) 00:00 미만이다 (경계값)")
    void rangeBoundaries() {
        String account = openAccount();
        createPayment(account, 1, seoul(2026, 11, 30, 23, 59, 59));   // from 직전 → 제외
        createPayment(account, 2, seoul(2026, 12, 1, 0, 0, 0));       // from 정각 → 포함
        createPayment(account, 3, seoul(2026, 12, 3, 23, 59, 59));    // to 당일 마지막 → 포함
        createPayment(account, 4, seoul(2026, 12, 4, 0, 0, 0));       // to+1일 정각 → 제외

        PageResponse<PaymentResponse> page = paymentService.getHistory(account, FROM, TO, PageRequest.of(0, 20));

        assertThat(amounts(page)).containsExactly(3, 2);              // 결제 시각 내림차순
        assertThat(page.totalElements()).isEqualTo(2);
    }

    @Test
    @DisplayName("결제 시각이 같으면 ID 내림차순(나중에 만든 결제가 먼저)")
    void tieBreakById() {
        String account = openAccount();
        createPayment(account, 10, seoul(2026, 12, 2, 12, 0, 0));
        createPayment(account, 20, seoul(2026, 12, 2, 12, 0, 0));
        createPayment(account, 30, seoul(2026, 12, 2, 12, 0, 0));

        assertThat(amounts(paymentService.getHistory(account, FROM, TO, PageRequest.of(0, 20))))
                .containsExactly(30, 20, 10);
    }

    @Test
    @DisplayName("페이지 나누기: 전체 개수·페이지 수·마지막 페이지가 맞다")
    void paging() {
        String account = openAccount();
        for (int i = 1; i <= 5; i++) {
            createPayment(account, i * 100, seoul(2026, 12, 2, 12, i, 0));
        }

        PageResponse<PaymentResponse> first = paymentService.getHistory(account, FROM, TO, PageRequest.of(0, 2));
        PageResponse<PaymentResponse> last = paymentService.getHistory(account, FROM, TO, PageRequest.of(2, 2));

        assertThat(first.totalElements()).isEqualTo(5);
        assertThat(first.totalPages()).isEqualTo(3);
        assertThat(amounts(first)).containsExactly(500, 400);
        assertThat(amounts(last)).containsExactly(100);
    }

    @Test
    @DisplayName("다른 통장의 결제는 섞이지 않는다")
    void onlyOwnAccount() {
        String mine = openAccount();
        String other = openAccount();
        createPayment(mine, 111, seoul(2026, 12, 2, 12, 0, 0));
        createPayment(other, 999, seoul(2026, 12, 2, 12, 0, 0));

        assertThat(amounts(paymentService.getHistory(mine, FROM, TO, PageRequest.of(0, 20)))).containsExactly(111);
    }

    @Test
    @DisplayName("클라이언트가 sort를 보내도 무시하고 결제 시각 내림차순을 유지한다")
    void clientSortIsIgnored() {
        String account = openAccount();
        createPayment(account, 300, seoul(2026, 12, 2, 10, 0, 0));
        createPayment(account, 100, seoul(2026, 12, 2, 11, 0, 0));
        createPayment(account, 200, seoul(2026, 12, 2, 12, 0, 0));

        PageResponse<PaymentResponse> page = paymentService.getHistory(account, FROM, TO,
                PageRequest.of(0, 20, Sort.by("amount").ascending()));

        assertThat(amounts(page)).containsExactly(200, 100, 300);
    }

    @Test
    @DisplayName("DB 제약: 같은 결제에 PAYMENT 원장을 두 번 쓸 수 없다 (이중 출금 방지 UNIQUE)")
    void duplicateLedgerIsRejectedByDatabase() {
        String account = openAccountWithBalance(50_000);
        String txId = createPayment(account, 9_000, seoul(2026, 12, 2, 12, 0, 0)).transactionId();
        Long accountId = jdbc.queryForObject("SELECT id FROM mock_account WHERE fintech_use_num = ?", Long.class, account);
        Long paymentId = jdbc.queryForObject("SELECT id FROM mock_payment WHERE transaction_id = ?", Long.class, txId);
        String insert = "INSERT INTO mock_ledger (account_id, payment_id, entry_type, amount, balance_after, created_at) "
                + "VALUES (?, ?, 'PAYMENT', -9000, 41000, NOW())";

        jdbc.update(insert, accountId, paymentId);

        assertThatThrownBy(() -> jdbc.update(insert, accountId, paymentId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
