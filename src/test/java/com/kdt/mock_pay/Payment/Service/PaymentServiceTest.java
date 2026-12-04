package com.kdt.mock_pay.Payment.Service;

import com.kdt.mock_pay.Account.Entity.Account;
import com.kdt.mock_pay.Account.Entity.Ledger;
import com.kdt.mock_pay.Account.Entity.LedgerEntryType;
import com.kdt.mock_pay.Account.Repository.AccountRepository;
import com.kdt.mock_pay.Account.Repository.LedgerRepository;
import com.kdt.mock_pay.Client.MerchantClient;
import com.kdt.mock_pay.Client.dto.ApprovedPaymentPayload;
import com.kdt.mock_pay.Client.dto.MerchantResponse;
import com.kdt.mock_pay.Client.dto.MerchantResponseBody;
import com.kdt.mock_pay.Payment.Entity.Delivery;
import com.kdt.mock_pay.Payment.Entity.DeliveryEventType;
import com.kdt.mock_pay.Payment.Entity.DeliveryStatus;
import com.kdt.mock_pay.Payment.Entity.DeliveryTrigger;
import com.kdt.mock_pay.Payment.Entity.FailureReason;
import com.kdt.mock_pay.Payment.Entity.Payment;
import com.kdt.mock_pay.Payment.Entity.PaymentStatus;
import com.kdt.mock_pay.Payment.Entity.RejectReason;
import com.kdt.mock_pay.Payment.Repository.DeliveryRepository;
import com.kdt.mock_pay.Payment.Repository.PaymentRepository;
import com.kdt.mock_pay.Payment.dto.PaymentCreateRequest;
import com.kdt.mock_pay.Payment.dto.PaymentResponse;
import com.kdt.mock_pay.global.Config.ClockConfig;
import com.kdt.mock_pay.global.Error.BusinessException;
import com.kdt.mock_pay.global.Error.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 결제 서비스 규칙을 DB·네트워크 없이 확인 (리포지토리·우리 서버 호출은 가짜로 대체)
@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final String FINTECH = "123456789012345678901234";
    private static final String TX = "tx_20261203_ABCDEFGH";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-03T03:00:00Z"), ClockConfig.SEOUL); // 12:00 KST

    @Mock AccountRepository accountRepository;
    @Mock PaymentRepository paymentRepository;
    @Mock TransactionIdGenerator transactionIdGenerator;
    @Mock LedgerRepository ledgerRepository;
    @Mock DeliveryRepository deliveryRepository;
    @Mock MerchantClient merchantClient;

    PaymentService service;
    Account account;

    @BeforeEach
    void setUp() {
        service = new PaymentService(accountRepository, paymentRepository, transactionIdGenerator,
                ledgerRepository, deliveryRepository, merchantClient, CLOCK);
        account = Account.open(FINTECH, "용선", "모의은행", LocalDateTime.of(2026, 12, 3, 9, 0));
    }

    // ---------- 헬퍼 ----------

    private Payment pendingPayment(int amount) {
        Payment payment = Payment.create(account, TX, amount, "김밥천국", "5812",
                LocalDateTime.of(2026, 12, 3, 11, 0), LocalDateTime.of(2026, 12, 3, 11, 0));
        when(paymentRepository.findByTransactionIdForUpdate(TX)).thenReturn(Optional.of(payment));
        return payment;
    }

    private Payment approvedPayment(int amount) {
        Payment payment = pendingPayment(amount);
        payment.approve(LocalDateTime.of(2026, 12, 3, 11, 1));
        return payment;
    }

    private void accountFound() {
        when(accountRepository.findByIdForUpdate(any())).thenReturn(Optional.of(account));
    }

    private MerchantResponse ok(String result) {
        return MerchantResponse.of(200, new MerchantResponseBody(result, null));
    }

    private MerchantResponse error(int httpCode, String code) {
        return MerchantResponse.of(httpCode, new MerchantResponseBody(null, code));
    }

    private BusinessException catchBusiness(Runnable action) {
        return (BusinessException) org.junit.jupiter.api.Assertions.assertThrows(BusinessException.class, action::run);
    }

    // ---------- M2 결제 만들기 ----------

    @Test
    @DisplayName("M2: 결제는 PENDING으로 저장되고 paidAt은 서울 시각으로 바뀐다")
    void create() {
        when(accountRepository.findByFintechUseNum(FINTECH)).thenReturn(Optional.of(account));
        when(transactionIdGenerator.generate()).thenReturn(TX);
        PaymentCreateRequest request = new PaymentCreateRequest(9_000, "  김밥천국  ", "5812",
                OffsetDateTime.parse("2026-12-03T03:30:00Z"));   // 서울 12:30

        PaymentResponse response = service.create(FINTECH, request);

        assertThat(response.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(response.transactionId()).isEqualTo(TX);
        assertThat(response.merchantName()).isEqualTo("김밥천국");   // 앞뒤 공백 제거
        assertThat(response.paidAt().toString()).isEqualTo("2026-12-03T12:30+09:00");
        verify(paymentRepository).save(any(Payment.class));
    }

    @Test
    @DisplayName("M2: 없는 통장이면 404 ACCOUNT_NOT_FOUND")
    void createAccountNotFound() {
        when(accountRepository.findByFintechUseNum(FINTECH)).thenReturn(Optional.empty());
        PaymentCreateRequest request = new PaymentCreateRequest(9_000, "김밥천국", "5812",
                OffsetDateTime.parse("2026-12-03T12:30:00+09:00"));

        assertThat(catchBusiness(() -> service.create(FINTECH, request)).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_NOT_FOUND);
        verify(paymentRepository, never()).save(any());
    }

    // ---------- M4 거절 ----------

    @Test
    @DisplayName("M4: PENDING 결제를 직접 거절하면 REJECTED(MANUAL)")
    void reject() {
        pendingPayment(9_000);

        PaymentResponse response = service.reject(TX);

        assertThat(response.status()).isEqualTo(PaymentStatus.REJECTED);
        assertThat(response.rejectReason()).isEqualTo(RejectReason.MANUAL);
        verifyNoInteractions(merchantClient);
    }

    @Test
    @DisplayName("M4: 이미 승인된 결제는 거절할 수 없다 (409)")
    void rejectApproved() {
        approvedPayment(9_000);

        assertThat(catchBusiness(() -> service.reject(TX)).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_PAYMENT_STATUS);
    }

    @Test
    @DisplayName("M4: 없는 거래 ID면 404 PAYMENT_NOT_FOUND")
    void rejectNotFound() {
        when(paymentRepository.findByTransactionIdForUpdate(TX)).thenReturn(Optional.empty());

        assertThat(catchBusiness(() -> service.reject(TX)).getErrorCode())
                .isEqualTo(ErrorCode.PAYMENT_NOT_FOUND);
    }

    // ---------- M3 승인 ----------

    @Test
    @DisplayName("M3: X1이 2xx면 APPROVED, 잔액 차감, PAYMENT 원장(음수)과 성공 기록 저장")
    void approveSuccess() {
        Payment payment = pendingPayment(9_000);
        account.deposit(10_000);
        accountFound();
        when(merchantClient.sendApproved(any(ApprovedPaymentPayload.class))).thenReturn(ok("RECORDED"));

        PaymentResponse response = service.approve(TX);

        assertThat(response.status()).isEqualTo(PaymentStatus.APPROVED);
        assertThat(account.getBalance()).isEqualTo(1_000);

        ArgumentCaptor<Ledger> ledger = ArgumentCaptor.forClass(Ledger.class);
        verify(ledgerRepository).save(ledger.capture());
        assertThat(ledger.getValue().getEntryType()).isEqualTo(LedgerEntryType.PAYMENT);
        assertThat(ledger.getValue().getAmount()).isEqualTo(-9_000);
        assertThat(ledger.getValue().getBalanceAfter()).isEqualTo(1_000);

        ArgumentCaptor<Delivery> delivery = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository).save(delivery.capture());
        assertThat(delivery.getValue().getEventType()).isEqualTo(DeliveryEventType.APPROVE);
        assertThat(delivery.getValue().getTriggerType()).isEqualTo(DeliveryTrigger.USER);
        assertThat(delivery.getValue().getStatus()).isEqualTo(DeliveryStatus.SUCCESS);
        assertThat(delivery.getValue().getResult()).isEqualTo("RECORDED");
        assertThat(payment.getApprovedAt()).isEqualTo(LocalDateTime.of(2026, 12, 3, 12, 0));
    }

    @Test
    @DisplayName("M3: X1에 보내는 본문의 paidAt에는 +09:00이 붙는다")
    void approveSendsOffsetPaidAt() {
        pendingPayment(9_000);
        account.deposit(10_000);
        accountFound();
        when(merchantClient.sendApproved(any())).thenReturn(ok("RECORDED"));

        service.approve(TX);

        ArgumentCaptor<ApprovedPaymentPayload> payload = ArgumentCaptor.forClass(ApprovedPaymentPayload.class);
        verify(merchantClient).sendApproved(payload.capture());
        assertThat(payload.getValue().transactionId()).isEqualTo(TX);
        assertThat(payload.getValue().fintechUseNum()).isEqualTo(FINTECH);
        assertThat(payload.getValue().amount()).isEqualTo(9_000);
        assertThat(payload.getValue().paidAt()).isEqualTo("2026-12-03T11:00+09:00");
    }

    @Test
    @DisplayName("M3: 잔액이 부족하면 X1을 보내지 않고 REJECTED(INSUFFICIENT_BALANCE)")
    void approveInsufficientBalance() {
        pendingPayment(9_000);
        account.deposit(8_999);
        accountFound();

        PaymentResponse response = service.approve(TX);

        assertThat(response.status()).isEqualTo(PaymentStatus.REJECTED);
        assertThat(response.rejectReason()).isEqualTo(RejectReason.INSUFFICIENT_BALANCE);
        assertThat(account.getBalance()).isEqualTo(8_999);
        verifyNoInteractions(merchantClient);
        verify(deliveryRepository, never()).save(any());
    }

    @Test
    @DisplayName("M3: 잔액이 결제 금액과 같으면 승인된다 (경계값)")
    void approveExactBalance() {
        pendingPayment(9_000);
        account.deposit(9_000);
        accountFound();
        when(merchantClient.sendApproved(any())).thenReturn(ok("RECORDED"));

        assertThat(service.approve(TX).status()).isEqualTo(PaymentStatus.APPROVED);
        assertThat(account.getBalance()).isZero();
    }

    @Test
    @DisplayName("M3: X1이 4xx면 FAILED(MERCHANT_REJECTED), 잔액 그대로, 망취소 없음")
    void approveMerchantRejected() {
        pendingPayment(9_000);
        account.deposit(10_000);
        accountFound();
        when(merchantClient.sendApproved(any())).thenReturn(error(400, "VALIDATION_ERROR"));

        PaymentResponse response = service.approve(TX);

        assertThat(response.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_REJECTED);
        assertThat(account.getBalance()).isEqualTo(10_000);
        verify(merchantClient, never()).sendCanceled(anyString());
        verify(ledgerRepository, never()).save(any());
    }

    @Test
    @DisplayName("M3: X1이 5xx면 FAILED(MERCHANT_ERROR), 망취소 없음")
    void approveMerchantError() {
        pendingPayment(9_000);
        account.deposit(10_000);
        accountFound();
        when(merchantClient.sendApproved(any())).thenReturn(error(500, "INTERNAL_SERVER_ERROR"));

        PaymentResponse response = service.approve(TX);

        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_ERROR);
        verify(merchantClient, never()).sendCanceled(anyString());
    }

    @Test
    @DisplayName("M3: X1 타임아웃이면 FAILED(MERCHANT_TIMEOUT) 후 망취소 X2를 1회 보낸다")
    void approveTimeoutSendsNetCancel() {
        pendingPayment(9_000);
        account.deposit(10_000);
        accountFound();
        when(merchantClient.sendApproved(any())).thenReturn(MerchantResponse.timeout());
        when(merchantClient.sendCanceled(TX)).thenReturn(ok("CANCELED"));

        PaymentResponse response = service.approve(TX);

        assertThat(response.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_TIMEOUT);
        assertThat(account.getBalance()).isEqualTo(10_000);                 // 잔액 변동 없음
        verify(merchantClient, times(1)).sendCanceled(TX);

        ArgumentCaptor<Delivery> delivery = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository, times(2)).save(delivery.capture());
        Delivery approveLog = delivery.getAllValues().get(0);
        Delivery netCancelLog = delivery.getAllValues().get(1);
        assertThat(approveLog.getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(approveLog.getHttpCode()).isNull();
        assertThat(approveLog.getRespondedAt()).isNull();                   // 타임아웃이면 응답 시각 없음
        assertThat(netCancelLog.getEventType()).isEqualTo(DeliveryEventType.CANCEL);
        assertThat(netCancelLog.getTriggerType()).isEqualTo(DeliveryTrigger.NET_CANCEL);
        assertThat(netCancelLog.getStatus()).isEqualTo(DeliveryStatus.SUCCESS);
    }

    @Test
    @DisplayName("M3: X1 연결 실패(우리 서버 꺼짐)면 FAILED(MERCHANT_UNREACHABLE)이고 망취소는 보내지 않는다")
    void approveUnreachableSkipsNetCancel() {
        pendingPayment(9_000);
        account.deposit(10_000);
        accountFound();
        when(merchantClient.sendApproved(any())).thenReturn(MerchantResponse.unreachable());

        PaymentResponse response = service.approve(TX);

        assertThat(response.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(response.failureReason()).isEqualTo(FailureReason.MERCHANT_UNREACHABLE);
        assertThat(account.getBalance()).isEqualTo(10_000);
        verify(merchantClient, never()).sendCanceled(anyString());          // 요청이 닿지 않았으므로 X2 불필요

        ArgumentCaptor<Delivery> delivery = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository, times(1)).save(delivery.capture());      // 호출 기록은 X1 한 건뿐
        assertThat(delivery.getValue().getErrorType()).isEqualTo(FailureReason.MERCHANT_UNREACHABLE);
        assertThat(delivery.getValue().getRespondedAt()).isNull();
    }

    @Test
    @DisplayName("M3: 망취소까지 실패해도 결제는 FAILED, 실패 기록을 남기고 예외는 던지지 않는다")
    void approveTimeoutNetCancelFails() {
        pendingPayment(9_000);
        account.deposit(10_000);
        accountFound();
        when(merchantClient.sendApproved(any())).thenReturn(MerchantResponse.timeout());
        when(merchantClient.sendCanceled(TX)).thenReturn(MerchantResponse.timeout());

        PaymentResponse response = service.approve(TX);

        assertThat(response.status()).isEqualTo(PaymentStatus.FAILED);
        ArgumentCaptor<Delivery> delivery = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository, times(2)).save(delivery.capture());
        Delivery netCancelLog = delivery.getAllValues().get(1);
        assertThat(netCancelLog.getTriggerType()).isEqualTo(DeliveryTrigger.NET_CANCEL);
        assertThat(netCancelLog.getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(netCancelLog.getErrorType()).isEqualTo(FailureReason.MERCHANT_TIMEOUT);
        verify(merchantClient, times(1)).sendCanceled(TX);                  // 재시도 없음
    }

    @Test
    @DisplayName("M3: PENDING이 아니면 X1을 보내지 않고 409")
    void approveNotPending() {
        approvedPayment(9_000);

        assertThat(catchBusiness(() -> service.approve(TX)).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_PAYMENT_STATUS);
        verifyNoInteractions(merchantClient);
    }

    @Test
    @DisplayName("M3: 없는 거래 ID면 404")
    void approveNotFound() {
        when(paymentRepository.findByTransactionIdForUpdate(TX)).thenReturn(Optional.empty());

        assertThat(catchBusiness(() -> service.approve(TX)).getErrorCode())
                .isEqualTo(ErrorCode.PAYMENT_NOT_FOUND);
        verifyNoInteractions(merchantClient);
    }

    // ---------- M5 취소 ----------

    @Test
    @DisplayName("M5: X2가 2xx면 CANCELED, 잔액 환불, REFUND 원장(양수)과 성공 기록 저장")
    void cancelSuccess() {
        Payment payment = approvedPayment(9_000);
        account.deposit(1_000);                      // 승인 후 남은 잔액이 1,000원인 상황
        accountFound();
        when(merchantClient.sendCanceled(TX)).thenReturn(ok("CANCELED"));

        PaymentResponse response = service.cancel(TX);

        assertThat(response.status()).isEqualTo(PaymentStatus.CANCELED);
        assertThat(payment.getCanceledAt()).isEqualTo(LocalDateTime.of(2026, 12, 3, 12, 0));
        assertThat(account.getBalance()).isEqualTo(10_000);

        ArgumentCaptor<Ledger> ledger = ArgumentCaptor.forClass(Ledger.class);
        verify(ledgerRepository).save(ledger.capture());
        assertThat(ledger.getValue().getEntryType()).isEqualTo(LedgerEntryType.REFUND);
        assertThat(ledger.getValue().getAmount()).isEqualTo(9_000);
        assertThat(ledger.getValue().getBalanceAfter()).isEqualTo(10_000);

        ArgumentCaptor<Delivery> delivery = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository).save(delivery.capture());
        assertThat(delivery.getValue().getEventType()).isEqualTo(DeliveryEventType.CANCEL);
        assertThat(delivery.getValue().getTriggerType()).isEqualTo(DeliveryTrigger.USER);
        assertThat(delivery.getValue().getStatus()).isEqualTo(DeliveryStatus.SUCCESS);
    }

    @Test
    @DisplayName("M5: 우리 서버가 X2를 거절(4xx)하면 502, 결제는 APPROVED·잔액 그대로, 실패 기록은 남는다")
    void cancelMerchantRejected() {
        Payment payment = approvedPayment(9_000);
        account.deposit(1_000);
        accountFound();
        when(merchantClient.sendCanceled(TX)).thenReturn(error(409, "CHALLENGE_ENDED"));

        BusinessException e = catchBusiness(() -> service.cancel(TX));

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CANCEL_NOT_DELIVERED);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.APPROVED);
        assertThat(account.getBalance()).isEqualTo(1_000);
        verify(ledgerRepository, never()).save(any());

        ArgumentCaptor<Delivery> delivery = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository).save(delivery.capture());
        assertThat(delivery.getValue().getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(delivery.getValue().getErrorType()).isEqualTo(FailureReason.MERCHANT_REJECTED);
        assertThat(delivery.getValue().getResult()).isEqualTo("CHALLENGE_ENDED");
        assertThat(delivery.getValue().getHttpCode()).isEqualTo(409);
    }

    @Test
    @DisplayName("M5: X2가 5xx면 502, 결제는 APPROVED 유지")
    void cancelMerchantError() {
        Payment payment = approvedPayment(9_000);
        accountFound();
        when(merchantClient.sendCanceled(TX)).thenReturn(error(500, "INTERNAL_SERVER_ERROR"));

        assertThat(catchBusiness(() -> service.cancel(TX)).getErrorCode())
                .isEqualTo(ErrorCode.CANCEL_NOT_DELIVERED);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.APPROVED);
    }

    @Test
    @DisplayName("M5: X2 타임아웃이면 502, 호출 기록은 응답 시각 없이 남는다")
    void cancelTimeout() {
        approvedPayment(9_000);
        accountFound();
        when(merchantClient.sendCanceled(TX)).thenReturn(MerchantResponse.timeout());

        assertThat(catchBusiness(() -> service.cancel(TX)).getErrorCode())
                .isEqualTo(ErrorCode.CANCEL_NOT_DELIVERED);

        ArgumentCaptor<Delivery> delivery = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository).save(delivery.capture());
        assertThat(delivery.getValue().getErrorType()).isEqualTo(FailureReason.MERCHANT_TIMEOUT);
        assertThat(delivery.getValue().getRespondedAt()).isNull();
    }

    @Test
    @DisplayName("M5: APPROVED가 아니면 X2를 보내지 않고 409 (PENDING·이미 취소된 결제)")
    void cancelNotApproved() {
        pendingPayment(9_000);

        assertThat(catchBusiness(() -> service.cancel(TX)).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_PAYMENT_STATUS);
        verifyNoInteractions(merchantClient);
    }

    @Test
    @DisplayName("M5: 없는 거래 ID면 404")
    void cancelNotFound() {
        when(paymentRepository.findByTransactionIdForUpdate(TX)).thenReturn(Optional.empty());

        assertThat(catchBusiness(() -> service.cancel(TX)).getErrorCode())
                .isEqualTo(ErrorCode.PAYMENT_NOT_FOUND);
    }

    // ---------- M6 결제 내역 ----------

    @Test
    @DisplayName("M6: from이 to보다 늦으면 400 VALIDATION_ERROR")
    void historyFromAfterTo() {
        assertThat(catchBusiness(() ->
                service.getHistory(FINTECH, LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 1), PageRequest.of(0, 20)))
                .getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        verifyNoInteractions(accountRepository);
    }

    @Test
    @DisplayName("M6: 없는 통장이면 404 ACCOUNT_NOT_FOUND")
    void historyAccountNotFound() {
        when(accountRepository.findByFintechUseNum(FINTECH)).thenReturn(Optional.empty());

        assertThat(catchBusiness(() ->
                service.getHistory(FINTECH, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3), PageRequest.of(0, 20)))
                .getErrorCode()).isEqualTo(ErrorCode.ACCOUNT_NOT_FOUND);
    }

    @Test
    @DisplayName("M6: to 당일을 포함하도록 [from 00:00, to+1일 00:00) 범위로 조회한다")
    void historyRange() {
        when(accountRepository.findByFintechUseNum(FINTECH)).thenReturn(Optional.of(account));
        Payment payment = Payment.create(account, TX, 9_000, "김밥천국", "5812",
                LocalDateTime.of(2026, 12, 3, 23, 59, 59), LocalDateTime.of(2026, 12, 3, 23, 59, 59));
        when(paymentRepository.findHistory(any(), any(), any(), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(payment), PageRequest.of(0, 20), 1));

        var result = service.getHistory(FINTECH, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3), PageRequest.of(0, 20));

        verify(paymentRepository).findHistory(any(), org.mockito.ArgumentMatchers.eq(LocalDateTime.of(2026, 12, 1, 0, 0)),
                org.mockito.ArgumentMatchers.eq(LocalDateTime.of(2026, 12, 4, 0, 0)), any());
        assertThat(result.totalElements()).isEqualTo(1);
        assertThat(result.content()).hasSize(1);
        assertThat(result.content().get(0).transactionId()).isEqualTo(TX);
    }
}
