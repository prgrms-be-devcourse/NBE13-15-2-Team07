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

/**
 * 결제 API의 입구 (기본 경로 {@code /mock-pay}).
 *
 * <p>요청을 받아 경로·본문 형식을 검증하고 {@link PaymentService}에 넘기는 역할만 한다.
 * 업무 규칙(상태 확인, 잔액 확인, 우리 서버 호출 등)은 모두 서비스가 처리한다.
 *
 * <pre>
 *  POST /accounts/{fintechUseNum}/payments     M2 결제 만들기 (PENDING)   → 201
 *  POST /payments/{transactionId}/approve      M3 승인 (X1 전송)          → 200
 *  POST /payments/{transactionId}/reject       M4 거절                    → 200
 *  POST /payments/{transactionId}/cancel       M5 승인 취소 (X2 전송)     → 200 / 502
 *  GET  /accounts/{fintechUseNum}/payments     M6 결제 내역 (기간·페이징) → 200
 * </pre>
 *
 * <p>정상 흐름 예: M2로 결제 생성 → M3 승인 → (필요하면) M5 취소.
 * 거래 ID 형식({@code tx_8자리날짜_8자리코드})이 틀리면 서비스까지 가지 않고 400을 돌려준다.
 */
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
    // from·to는 yyyy-MM-dd 날짜(둘 다 필수). page, size 쿼리 파라미터는 스프링이 Pageable로 변환해 준다.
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
    // 우리 서버 전달 실패(FAILED)나 잔액 부족(REJECTED)도 "요청 처리는 정상"이므로 200이고, 결과는 status로 구분한다.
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
