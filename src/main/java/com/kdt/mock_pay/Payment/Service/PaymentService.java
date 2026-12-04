package com.kdt.mock_pay.Payment.Service;

import com.kdt.mock_pay.Account.Entity.Account;
import com.kdt.mock_pay.Account.Repository.AccountRepository;
import com.kdt.mock_pay.Payment.Entity.Payment;
import com.kdt.mock_pay.Payment.Repository.PaymentRepository;
import com.kdt.mock_pay.Payment.dto.PaymentCreateRequest;
import com.kdt.mock_pay.Payment.dto.PaymentResponse;
import com.kdt.mock_pay.global.Config.ClockConfig;
import com.kdt.mock_pay.global.Error.BusinessException;
import com.kdt.mock_pay.global.Error.ErrorCode;
import com.kdt.mock_pay.Payment.Entity.RejectReason;
import com.kdt.mock_pay.global.Util.DateTimes;
import com.kdt.mock_pay.global.Util.PageResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kdt.mock_pay.Account.Entity.Ledger;
import com.kdt.mock_pay.Account.Repository.LedgerRepository;
import com.kdt.mock_pay.Client.MerchantClient;
import com.kdt.mock_pay.Client.dto.ApprovedPaymentPayload;
import com.kdt.mock_pay.Client.dto.MerchantResponse;
import com.kdt.mock_pay.Payment.Entity.Delivery;
import com.kdt.mock_pay.Payment.Entity.DeliveryEventType;
import com.kdt.mock_pay.Payment.Entity.DeliveryTrigger;
import com.kdt.mock_pay.Payment.Repository.DeliveryRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final AccountRepository accountRepository;
    private final PaymentRepository paymentRepository;
    private final TransactionIdGenerator transactionIdGenerator;
    private final LedgerRepository ledgerRepository;
    private final DeliveryRepository deliveryRepository;
    private final MerchantClient merchantClient;
    private final Clock clock;

    @Transactional
    public PaymentResponse create(String fintechUseNum, PaymentCreateRequest request){
        Account account = accountRepository.findByFintechUseNum(fintechUseNum)
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        LocalDateTime paidAt = request.paidAt()
                .atZoneSameInstant(ClockConfig.SEOUL)
                .toLocalDateTime()
                .truncatedTo(ChronoUnit.SECONDS);

        Payment payment = Payment.create(
                account,
                transactionIdGenerator.generate(),
                request.amount(),
                request.merchantName().strip(),
                request.merchantCategoryCode(),
                paidAt,
                DateTimes.now(clock)
        );

        paymentRepository.save(payment);

        return PaymentResponse.from(payment);
    }

    // M4 : 결제 직접 거절 (PENDING만 가능, 아니면 409)
    @Transactional
    public PaymentResponse reject(String transactionId) {
        Payment payment = paymentRepository.findByTransactionIdForUpdate(transactionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));

        payment.reject(RejectReason.MANUAL, DateTimes.now(clock));

        return PaymentResponse.from(payment);
    }

    // M3 : 승인 → X1 전송 → 결과에 따라 APPROVED / FAILED (재시도 없음)
    @Transactional
    public PaymentResponse approve(String transactionId) {
        // 1. 결제 잠금 조회, PENDING이 아니면 X1을 보내기 전에 409
        Payment payment = paymentRepository.findByTransactionIdForUpdate(transactionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
        if (!payment.isPending()) {
            throw new BusinessException(ErrorCode.INVALID_PAYMENT_STATUS);
        }

        // 2. 통장 잠금 조회 (잔액 확인·차감이 다른 요청과 겹치지 않게)
        Account account = accountRepository.findByIdForUpdate(payment.getAccount().getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        // 3. 잔액 부족이면 X1을 보내지 않고 자동 거절
        LocalDateTime requestedAt = DateTimes.now(clock);
        if (!account.canPay(payment.getAmount())) {
            payment.reject(RejectReason.INSUFFICIENT_BALANCE, requestedAt);
            return PaymentResponse.from(payment);
        }

        // 4. 우리 서버로 X1 전송
        MerchantResponse response = merchantClient.sendApproved(ApprovedPaymentPayload.from(payment));
        LocalDateTime respondedAt = DateTimes.now(clock);

        // 5. 결과 반영
        if (response.isSuccess()) {
            applyApproved(payment, account, response, requestedAt, respondedAt);
        } else {
            applyFailed(payment, response, requestedAt, respondedAt);
        }
        return PaymentResponse.from(payment);
    }

    // X1 2xx : 잔액 차감 + 승인 + 원장 + 호출 기록
    private void applyApproved(Payment payment, Account account, MerchantResponse response,
                               LocalDateTime requestedAt, LocalDateTime respondedAt) {
        long balanceAfter = account.withdraw(payment.getAmount());
        payment.approve(respondedAt);
        ledgerRepository.save(Ledger.payment(payment, balanceAfter, respondedAt));
        deliveryRepository.save(Delivery.success(payment, DeliveryEventType.APPROVE, DeliveryTrigger.USER,
                response.httpCode(), response.result(), requestedAt, respondedAt));
    }

    // X1 실패 : FAILED + 호출 기록 (잔액은 그대로)
    private void applyFailed(Payment payment, MerchantResponse response,
                             LocalDateTime requestedAt, LocalDateTime respondedAt) {
        payment.fail(response.failureReason(), respondedAt);
        deliveryRepository.save(Delivery.failure(payment, DeliveryEventType.APPROVE, DeliveryTrigger.USER,
                response.failureReason(), response.httpCode(), response.result(),
                requestedAt, response.hasResponse() ? respondedAt : null));   // 응답을 못 받았으면(타임아웃·연결 실패) 응답 시각 없음
        // 4xx·5xx는 우리 서버가 "처리 안 함"을 응답으로 알려 준 것 → 망취소 불필요
        // 타임아웃만 결과를 모르니 되돌림
        if (response.isTimeout()) {
            netCancel(payment);
        }
    }

    // 망취소 : X1 타임아웃 직후 X2를 1회 전송 (결제는 FAILED 그대로, 잔액도 그대로)
    private void netCancel(Payment payment) {
        LocalDateTime requestedAt = DateTimes.now(clock);
        MerchantResponse response = merchantClient.sendCanceled(payment.getTransactionId());
        LocalDateTime respondedAt = DateTimes.now(clock);

        if (response.isSuccess()) {
            // CANCELED(우리 서버에 남아 있던 기록 삭제) 또는 NOT_RECORDED(남은 기록 없음)
            deliveryRepository.save(Delivery.success(payment, DeliveryEventType.CANCEL, DeliveryTrigger.NET_CANCEL,
                    response.httpCode(), response.result(), requestedAt, respondedAt));
            log.info("Net cancel done. txId={}, result={}", payment.getTransactionId(), response.result());
            return;
        }

        // 망취소까지 실패 : 우리 서버에 기록이 남았을 수 있음 → 기록으로 남겨 수동 확인
        deliveryRepository.save(Delivery.failure(payment, DeliveryEventType.CANCEL, DeliveryTrigger.NET_CANCEL,
                response.failureReason(), response.httpCode(), response.result(),
                requestedAt, response.hasResponse() ? respondedAt : null));
        log.warn("Net cancel failed. Merchant may still have the record. txId={}", payment.getTransactionId());
    }

    // M6 : 결제 내역 (from~to 하루 전체 포함, 결제 시각 내림차순)
    @Transactional(readOnly = true)
    public PageResponse<PaymentResponse> getHistory(String fintechUseNum, LocalDate from, LocalDate to,
                                                    Pageable pageable) {
        // 1. from이 to보다 늦으면 400
        if (from.isAfter(to)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        // 2. 통장 확인
        Account account = accountRepository.findByFintechUseNum(fintechUseNum)
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        // 3. 날짜 → 시각 범위 : from 00:00 이상, (to + 1일) 00:00 미만
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();

        // 4. 정렬은 쿼리의 order by만 쓰도록 page·size만 남김
        Pageable pageOnly = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());

        Page<PaymentResponse> page = paymentRepository.findHistory(account, start, end, pageOnly)
                .map(PaymentResponse::from);
        return PageResponse.from(page);
    }

    // M5 : 승인 취소 → X2 전송 → 2xx면 CANCELED + 환불, 실패면 APPROVED 유지 + 502
    // noRollbackFor : 502를 던져도 호출 기록(mock_delivery)은 남겨야 해서 롤백하지 않음
    @Transactional(noRollbackFor = BusinessException.class)
    public PaymentResponse cancel(String transactionId) {
        // 1. 결제 잠금 조회, APPROVED가 아니면 X2를 보내기 전에 409
        Payment payment = paymentRepository.findByTransactionIdForUpdate(transactionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
        if (!payment.isApproved()) {
            throw new BusinessException(ErrorCode.INVALID_PAYMENT_STATUS);
        }

        // 2. 통장 잠금 조회 (승인과 같은 순서 : 결제 → 통장)
        Account account = accountRepository.findByIdForUpdate(payment.getAccount().getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        // 3. 우리 서버로 X2 전송
        LocalDateTime requestedAt = DateTimes.now(clock);
        MerchantResponse response = merchantClient.sendCanceled(transactionId);
        LocalDateTime respondedAt = DateTimes.now(clock);

        // 4-1. 성공 : 취소 + 환불 + 원장 + 호출 기록
        if (response.isSuccess()) {
            payment.cancel(respondedAt);
            long balanceAfter = account.deposit(payment.getAmount());
            ledgerRepository.save(Ledger.refund(payment, balanceAfter, respondedAt));
            deliveryRepository.save(Delivery.success(payment, DeliveryEventType.CANCEL, DeliveryTrigger.USER,
                    response.httpCode(), response.result(), requestedAt, respondedAt));
            return PaymentResponse.from(payment);
        }

        // 4-2. 실패 : 결제·잔액은 그대로, 호출 기록만 남기고 502
        deliveryRepository.save(Delivery.failure(payment, DeliveryEventType.CANCEL, DeliveryTrigger.USER,
                response.failureReason(), response.httpCode(), response.result(),
                requestedAt, response.hasResponse() ? respondedAt : null));
        throw new BusinessException(ErrorCode.CANCEL_NOT_DELIVERED);
    }
}
