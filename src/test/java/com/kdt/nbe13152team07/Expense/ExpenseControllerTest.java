package com.kdt.nbe13152team07.Expense;

import com.kdt.nbe13152team07.global.common.SliceResponse;
import com.kdt.nbe13152team07.global.security.LoginUser;
import com.kdt.nbe13152team07.payment.security.ApiKeyAuthFilter;
import com.kdt.nbe13152team07.user.entity.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * E2 지출 목록 컨트롤러 테스트.
 */
@WebMvcTest(
        controllers = ExpenseController.class,
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = ApiKeyAuthFilter.class
        )
)
@AutoConfigureMockMvc(addFilters = false)
@TestPropertySource(properties = {
        "spring.security.oauth2.client.registration.kakao.client-id=test-client-id",
        "spring.security.oauth2.client.registration.kakao.client-secret=test-client-secret"
})
class ExpenseControllerTest {

    private static final long LOGIN_USER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ExpenseService expenseService;

    // ===== 테스트용 헬퍼 =====

    /** 필터 대신 로그인 사용자를 SecurityContextHolder에 직접 올린다. */
    private void loginAs(long userId) {
        LoginUser principal = new LoginUser(userId, Role.USER);
        var auth = new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
    }

    @AfterEach
    void clearLogin() {
        SecurityContextHolder.clearContext();
    }

    /** 명세 예시와 같은 모양의 응답: 합계 2개 + 지출 1건 + 페이지 정보 */
    private ExpenseSliceResponse sampleResponse() {
        ExpenseResponse item = new ExpenseResponse(
                10L, 9000, "식비", "김밥천국",
                OffsetDateTime.of(2026, 12, 1, 12, 30, 0, 0, ZoneOffset.ofHours(9)),
                false);
        return new ExpenseSliceResponse(
                9000L, 55000L,
                new SliceResponse<>(List.of(item), 0, 20, false));
    }

    // ===== 성공 =====

    @Nested
    @DisplayName("GET /api/expenses 성공")
    class Success {

        @Test
        @DisplayName("응답 JSON이 명세 모양과 같다 (합계 + content + 페이지 정보가 한 단계에 펼쳐짐)")
        void responseShape() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(expenseService.findMyExpenses(eq(LOGIN_USER_ID), any(ExpenseViewRequest.class), anyInt(), anyInt()))
                    .willReturn(sampleResponse());

            mockMvc.perform(get("/api/expenses")
                            .param("start", "2026-12-01")
                            .param("end", "2026-12-31"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalUsed").value(9000))
                    .andExpect(jsonPath("$.totalExcluded").value(55000))
                    .andExpect(jsonPath("$.content[0].expenseId").value(10))
                    .andExpect(jsonPath("$.content[0].amount").value(9000))
                    .andExpect(jsonPath("$.content[0].categoryName").value("식비"))
                    .andExpect(jsonPath("$.content[0].merchantName").value("김밥천국"))
                    .andExpect(jsonPath("$.content[0].excluded").value(false))
                    // spring.jackson.time-zone 설정대로 +09:00으로 나가는지
                    .andExpect(jsonPath("$.content[0].spentAt").value("2026-12-01T12:30:00+09:00"))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(20))
                    .andExpect(jsonPath("$.hasNext").value(false))
                    // @JsonUnwrapped가 빠지면 "slice": {...}로 한 번 감싸져서 나온다
                    .andExpect(jsonPath("$.slice").doesNotExist());
        }

        @Test
        @DisplayName("쿼리 파라미터가 ExpenseViewRequest와 page, size로 제대로 묶인다")
        void bindsParameters() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(expenseService.findMyExpenses(anyLong(), any(), anyInt(), anyInt()))
                    .willReturn(sampleResponse());

            mockMvc.perform(get("/api/expenses")
                            .param("start", "2026-12-01")
                            .param("end", "2026-12-15")
                            .param("categoryId", "3")
                            .param("page", "2")
                            .param("size", "10"))
                    .andExpect(status().isOk());

            // 서비스에 실제로 무엇이 넘어갔는지 꺼내서 확인
            ArgumentCaptor<ExpenseViewRequest> captor = ArgumentCaptor.forClass(ExpenseViewRequest.class);
            then(expenseService).should()
                    .findMyExpenses(eq(LOGIN_USER_ID), captor.capture(), eq(2), eq(10));

            ExpenseViewRequest request = captor.getValue();
            assertThat(request.start()).isEqualTo(LocalDate.of(2026, 12, 1));
            assertThat(request.end()).isEqualTo(LocalDate.of(2026, 12, 15));
            assertThat(request.categoryId()).isEqualTo(3L);
        }

        @Test
        @DisplayName("page, size를 안 보내면 기본값 0, 20 / categoryId를 안 보내면 null")
        void defaults() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(expenseService.findMyExpenses(anyLong(), any(), anyInt(), anyInt()))
                    .willReturn(sampleResponse());

            mockMvc.perform(get("/api/expenses")
                            .param("start", "2026-12-01")
                            .param("end", "2026-12-31"))
                    .andExpect(status().isOk());

            ArgumentCaptor<ExpenseViewRequest> captor = ArgumentCaptor.forClass(ExpenseViewRequest.class);
            then(expenseService).should()
                    .findMyExpenses(eq(LOGIN_USER_ID), captor.capture(), eq(0), eq(20));
            assertThat(captor.getValue().categoryId()).isNull();
        }

        @Test
        @DisplayName("시작일과 종료일이 같은 날이어도 통과 (하루 조회)")
        void sameDay() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(expenseService.findMyExpenses(anyLong(), any(), anyInt(), anyInt()))
                    .willReturn(sampleResponse());

            mockMvc.perform(get("/api/expenses")
                            .param("start", "2026-12-01")
                            .param("end", "2026-12-01"))
                    .andExpect(status().isOk());
        }
    }

    // ===== 보안: 다른 사람 지출 조회 방지 =====

    @Nested
    @DisplayName("사용자 식별")
    class Identity {

        @Test
        @DisplayName("userId를 파라미터로 보내도 무시하고 로그인 사용자의 id로 조회한다 (IDOR 방지)")
        void ignoresUserIdParam() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(expenseService.findMyExpenses(anyLong(), any(), anyInt(), anyInt()))
                    .willReturn(sampleResponse());

            mockMvc.perform(get("/api/expenses")
                            .param("start", "2026-12-01")
                            .param("end", "2026-12-31")
                            .param("userId", "999"))   // 남의 id를 넣어보는 공격 시도
                    .andExpect(status().isOk());

            then(expenseService).should()
                    .findMyExpenses(eq(LOGIN_USER_ID), any(), anyInt(), anyInt());
            then(expenseService).should(never())
                    .findMyExpenses(eq(999L), any(), anyInt(), anyInt());
        }
    }

    // ===== 검증 실패: 서비스까지 가면 안 된다 =====

    @Nested
    @DisplayName("GET /api/expenses 검증 실패 → 400")
    class Invalid {

        @Test
        @DisplayName("start가 없으면 400")
        void missingStart() throws Exception {
            loginAs(LOGIN_USER_ID);

            mockMvc.perform(get("/api/expenses")
                            .param("end", "2026-12-31"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors.start").exists());

            then(expenseService).should(never()).findMyExpenses(anyLong(), any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("end가 없으면 400")
        void missingEnd() throws Exception {
            loginAs(LOGIN_USER_ID);

            mockMvc.perform(get("/api/expenses")
                            .param("start", "2026-12-01"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors.end").exists());

            then(expenseService).should(never()).findMyExpenses(anyLong(), any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("시작일이 종료일보다 늦으면 400 (@AssertTrue)")
        void startAfterEnd() throws Exception {
            loginAs(LOGIN_USER_ID);

            mockMvc.perform(get("/api/expenses")
                            .param("start", "2026-12-31")
                            .param("end", "2026-12-01"))
                    .andExpect(status().isBadRequest());

            then(expenseService).should(never()).findMyExpenses(anyLong(), any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("날짜 형식이 틀리면 400")
        void wrongDateFormat() throws Exception {
            loginAs(LOGIN_USER_ID);

            mockMvc.perform(get("/api/expenses")
                            .param("start", "2026/12/01")
                            .param("end", "2026-12-31"))
                    .andExpect(status().isBadRequest());

            then(expenseService).should(never()).findMyExpenses(anyLong(), any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("page가 숫자가 아니면 400")
        void pageNotNumber() throws Exception {
            loginAs(LOGIN_USER_ID);

            mockMvc.perform(get("/api/expenses")
                            .param("start", "2026-12-01")
                            .param("end", "2026-12-31")
                            .param("page", "abc"))
                    .andExpect(status().isBadRequest());

            then(expenseService).should(never()).findMyExpenses(anyLong(), any(), anyInt(), anyInt());
        }
    }
}