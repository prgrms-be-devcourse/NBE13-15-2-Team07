package com.kdt.mock_pay.Account.Controller;

import com.kdt.mock_pay.Account.Service.AccountService;
import com.kdt.mock_pay.Account.dto.AccountResponse;
import com.kdt.mock_pay.global.Error.BusinessException;
import com.kdt.mock_pay.global.Error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 컨트롤러의 입력 검증과 오류 응답 형식을 확인 (DB 없이, 서비스는 가짜)
@WebMvcTest(AccountController.class)
class AccountControllerTest {

    private static final String NUM = "123456789012345678901234";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    AccountService accountService;

    @Test
    @DisplayName("M1: 정상 요청은 201")
    void open() throws Exception {
        when(accountService.open(any())).thenReturn(
                new AccountResponse(NUM, "용선", "모의은행", 0L, OffsetDateTime.parse("2026-12-03T12:00:00+09:00")));

        mvc.perform(post("/mock-pay/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerName\":\"용선\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fintechUseNum").value(NUM));
    }

    @Test
    @DisplayName("M1: 예금주가 비어 있으면 400 VALIDATION_ERROR와 fieldErrors")
    void openBlankOwner() throws Exception {
        mvc.perform(post("/mock-pay/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerName\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.ownerName").exists());
        verify(accountService, never()).open(any());
    }

    @Test
    @DisplayName("M1: 예금주 31자는 400")
    void openOwnerTooLong() throws Exception {
        mvc.perform(post("/mock-pay/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerName\":\"" + "가".repeat(31) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.ownerName").exists());
    }

    @Test
    @DisplayName("M1: JSON 문법 오류는 400 VALIDATION_ERROR")
    void openMalformedJson() throws Exception {
        mvc.perform(post("/mock-pay/accounts").contentType(MediaType.APPLICATION_JSON).content("{ownerName"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("M1: JSON이 아닌 Content-Type은 400 VALIDATION_ERROR")
    void openWrongContentType() throws Exception {
        mvc.perform(post("/mock-pay/accounts").contentType(MediaType.TEXT_PLAIN).content("hello"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("M8: 정상 번호는 200")
    void get200() throws Exception {
        when(accountService.find(NUM)).thenReturn(
                new AccountResponse(NUM, "용선", "모의은행", 5_000L, OffsetDateTime.parse("2026-12-03T12:00:00+09:00")));

        mvc.perform(get("/mock-pay/accounts/" + NUM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(5_000));
    }

    @Test
    @DisplayName("M8: 없는 번호는 404 ACCOUNT_NOT_FOUND")
    void getNotFound() throws Exception {
        when(accountService.find(NUM)).thenThrow(new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        mvc.perform(get("/mock-pay/accounts/" + NUM))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));
    }

    @Test
    @DisplayName("M8: 번호가 숫자 24자리가 아니면 서비스를 부르지 않고 400")
    void getInvalidNumber() throws Exception {
        mvc.perform(get("/mock-pay/accounts/12345"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors").isNotEmpty());
        mvc.perform(get("/mock-pay/accounts/12345678901234567890123x"))
                .andExpect(status().isBadRequest());
        verify(accountService, never()).find(any());
    }

    @Test
    @DisplayName("M7: 입금액 0원·1,000만 원 초과·누락은 400")
    void depositInvalidAmount() throws Exception {
        for (String body : new String[]{"{\"amount\":0}", "{\"amount\":10000001}", "{}", "{\"amount\":\"abc\"}"}) {
            mvc.perform(post("/mock-pay/accounts/" + NUM + "/deposits")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        verify(accountService, never()).deposit(any(), any());
    }

    @Test
    @DisplayName("M7: 없는 통장이면 404, 경계값 1원·1,000만 원은 통과")
    void deposit() throws Exception {
        when(accountService.deposit(eq(NUM), any())).thenThrow(new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        for (String body : new String[]{"{\"amount\":1}", "{\"amount\":10000000}"}) {
            mvc.perform(post("/mock-pay/accounts/" + NUM + "/deposits")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isNotFound())                       // 검증은 통과해서 서비스까지 도달
                    .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("지원하지 않는 메서드는 405, 없는 URL은 404")
    void methodNotAllowedAndNotFound() throws Exception {
        mvc.perform(delete("/mock-pay/accounts/" + NUM))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(get("/mock-pay/nothing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("처리하지 못한 예외는 내부 내용 없이 고정 문구의 500")
    void unexpectedError() throws Exception {
        when(accountService.find(NUM)).thenThrow(new IllegalStateException("DB password is secret"));

        mvc.perform(get("/mock-pay/accounts/" + NUM))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.message").value("서버 오류가 발생했습니다."));
    }
}
