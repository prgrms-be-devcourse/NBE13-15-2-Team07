package com.kdt.mock_pay.Payment.Controller;

import com.kdt.mock_pay.Payment.Service.PaymentService;
import com.kdt.mock_pay.Payment.dto.PaymentCreateRequest;
import com.kdt.mock_pay.Payment.dto.PaymentResponse;
import com.kdt.mock_pay.global.Util.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/mock-pay")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    // M2 : 결제 만들기 → 201
    @PostMapping("/accounts/{fintechUseNum}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse create(
            @PathVariable
            @Pattern(regexp = "\\d{24}", message = "핀테크이용번호는 숫자 24자리입니다.")
            String fintechUseNum,
            @Valid @RequestBody PaymentCreateRequest request) {
        return paymentService.create(fintechUseNum, request);
    }

    // M4 : 거절 → 200
    @PostMapping("/payments/{transactionId}/reject")
    public PaymentResponse reject(
            @PathVariable
            @Pattern(regexp = "tx_\\d{8}_[A-Z0-9]{8}", message = "거래 ID 형식이 올바르지 않습니다.")
            String transactionId) {
        return paymentService.reject(transactionId);
    }

    // M6 : 결제 내역 → 200, Page
    @GetMapping("/accounts/{fintechUseNum}/payments")
    public PageResponse<PaymentResponse> getHistory(
            @PathVariable
            @Pattern(regexp = "\\d{24}", message = "핀테크이용번호는 숫자 24자리입니다.")
            String fintechUseNum,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            Pageable pageable) {
        return paymentService.getHistory(fintechUseNum, from, to, pageable);
    }

    // M3 : 승인 → 200 (APPROVED, FAILED, 잔액 부족 REJECTED 모두 200)
    @PostMapping("/payments/{transactionId}/approve")
    public PaymentResponse approve(
            @PathVariable
            @Pattern(regexp = "tx_\\d{8}_[A-Z0-9]{8}", message = "거래 ID 형식이 올바르지 않습니다.")
            String transactionId) {
        return paymentService.approve(transactionId);
    }

    // M5 : 승인 취소 → 200 CANCELED, X2 실패면 502 CANCEL_NOT_DELIVERED
    @PostMapping("/payments/{transactionId}/cancel")
    public PaymentResponse cancel(
            @PathVariable
            @Pattern(regexp = "tx_\\d{8}_[A-Z0-9]{8}", message = "거래 ID 형식이 올바르지 않습니다.")
            String transactionId) {
        return paymentService.cancel(transactionId);
    }
}