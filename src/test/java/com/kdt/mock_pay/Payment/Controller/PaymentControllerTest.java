package com.kdt.mock_pay.Payment.Controller;

import com.kdt.mock_pay.Payment.Service.PaymentService;
import com.kdt.mock_pay.Payment.dto.PaymentResponse;
import com.kdt.mock_pay.global.Error.BusinessException;
import com.kdt.mock_pay.global.Error.ErrorCode;
import com.kdt.mock_pay.global.Util.PageResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 컨트롤러의 입력 검증과 오류 응답(상태 코드·code)을 확인 (DB 없이, 서비스는 가짜)
@WebMvcTest(PaymentController.class)
class PaymentControllerTest {

    private static final String NUM = "123456789012345678901234";
    private static final String TX = "tx_20261203_ABCDEFGH";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    PaymentService paymentService;

    private static final String VALID_BODY = """
            {"amount":9000,"merchantName":"김밥천국","merchantCategoryCode":"5812","paidAt":"2026-12-03T12:30:00+09:00"}
            """;

    // ---- M2 ----

    @Test
    @DisplayName("M2: 정상 요청은 201")
    void create() throws Exception {
        when(paymentService.create(eq(NUM), any())).thenReturn(null);

        mvc.perform(post("/mock-pay/accounts/" + NUM + "/payments")
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("M2: 금액·업종코드·결제 시각·가맹점명이 잘못되면 400과 필드별 오류")
    void createInvalid() throws Exception {
        String body = "{\"amount\":0,\"merchantName\":\"\",\"merchantCategoryCode\":\"58\"}";

        mvc.perform(post("/mock-pay/accounts/" + NUM + "/payments")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.amount").exists())
                .andExpect(jsonPath("$.fieldErrors.merchantName").exists())
                .andExpect(jsonPath("$.fieldErrors.merchantCategoryCode").exists())
                .andExpect(jsonPath("$.fieldErrors.paidAt").exists());
        verify(paymentService, never()).create(any(), any());
    }

    @Test
    @DisplayName("M2: 금액 경계값 (1,000만 원 초과·가맹점명 101자는 400)")
    void createBoundaries() throws Exception {
        String tooBig = VALID_BODY.replace("9000", "10000001");
        String longName = VALID_BODY.replace("김밥천국", "가".repeat(101));

        for (String body : new String[]{tooBig, longName}) {
            mvc.perform(post("/mock-pay/accounts/" + NUM + "/payments")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    @DisplayName("M2: 통장 번호가 24자리 숫자가 아니면 400")
    void createInvalidNumber() throws Exception {
        mvc.perform(post("/mock-pay/accounts/abc/payments")
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    // ---- M3·M4·M5 ----

    @Test
    @DisplayName("거래 ID 형식이 틀리면 승인·거절·취소 모두 서비스를 부르지 않고 400")
    void invalidTransactionId() throws Exception {
        for (String action : new String[]{"approve", "reject", "cancel"}) {
            mvc.perform(post("/mock-pay/payments/tx_bad/" + action))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        verify(paymentService, never()).approve(any());
        verify(paymentService, never()).reject(any());
        verify(paymentService, never()).cancel(any());
    }

    @Test
    @DisplayName("M3: 이미 처리된 결제를 승인하면 409 INVALID_PAYMENT_STATUS")
    void approveConflict() throws Exception {
        when(paymentService.approve(TX)).thenThrow(new BusinessException(ErrorCode.INVALID_PAYMENT_STATUS));

        mvc.perform(post("/mock-pay/payments/" + TX + "/approve"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_PAYMENT_STATUS"));
    }

    @Test
    @DisplayName("M3: 없는 거래 ID는 404 PAYMENT_NOT_FOUND")
    void approveNotFound() throws Exception {
        when(paymentService.approve(TX)).thenThrow(new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));

        mvc.perform(post("/mock-pay/payments/" + TX + "/approve"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PAYMENT_NOT_FOUND"));
    }

    @Test
    @DisplayName("M4: 이미 승인된 결제를 거절하면 409")
    void rejectConflict() throws Exception {
        when(paymentService.reject(TX)).thenThrow(new BusinessException(ErrorCode.INVALID_PAYMENT_STATUS));

        mvc.perform(post("/mock-pay/payments/" + TX + "/reject"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_PAYMENT_STATUS"));
    }

    @Test
    @DisplayName("M5: 취소(X2) 전달 실패는 502 CANCEL_NOT_DELIVERED")
    void cancelNotDelivered() throws Exception {
        when(paymentService.cancel(TX)).thenThrow(new BusinessException(ErrorCode.CANCEL_NOT_DELIVERED));

        mvc.perform(post("/mock-pay/payments/" + TX + "/cancel"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("CANCEL_NOT_DELIVERED"));
    }

    // ---- M6 ----

    @Test
    @DisplayName("M6: from·to 누락 또는 날짜 형식 오류는 400, 서비스를 부르지 않는다")
    void historyInvalidDates() throws Exception {
        mvc.perform(get("/mock-pay/accounts/" + NUM + "/payments"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(get("/mock-pay/accounts/" + NUM + "/payments").param("from", "2026-12-01"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/mock-pay/accounts/" + NUM + "/payments").param("from", "abc").param("to", "2026-12-03"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verify(paymentService, never()).getHistory(any(), any(), any(), any());
    }

    @Test
    @DisplayName("M6: from이 to보다 늦으면(서비스가 400을 던지면) 400")
    void historyFromAfterTo() throws Exception {
        when(paymentService.getHistory(eq(NUM), any(), any(), any()))
                .thenThrow(new BusinessException(ErrorCode.VALIDATION_ERROR));

        mvc.perform(get("/mock-pay/accounts/" + NUM + "/payments")
                        .param("from", "2026-12-05").param("to", "2026-12-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("M6: 페이지 크기는 기본 20, 최대 50으로 제한된다")
    void historyPageSize() throws Exception {
        when(paymentService.getHistory(eq(NUM), any(), any(), any()))
                .thenReturn(new PageResponse<PaymentResponse>(List.of(), 0, 20, 0, 0));
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);

        mvc.perform(get("/mock-pay/accounts/" + NUM + "/payments")
                        .param("from", "2026-12-01").param("to", "2026-12-03"))
                .andExpect(status().isOk());
        mvc.perform(get("/mock-pay/accounts/" + NUM + "/payments")
                        .param("from", "2026-12-01").param("to", "2026-12-03").param("size", "1000"))
                .andExpect(status().isOk());

        verify(paymentService, org.mockito.Mockito.times(2))
                .getHistory(eq(NUM), eq(LocalDate.of(2026, 12, 1)), eq(LocalDate.of(2026, 12, 3)), pageable.capture());
        assertThat(pageable.getAllValues().get(0).getPageSize()).isEqualTo(20);
        assertThat(pageable.getAllValues().get(1).getPageSize()).isEqualTo(50);
    }
}
