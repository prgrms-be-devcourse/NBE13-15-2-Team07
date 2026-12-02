package com.kdt.nbe13152team07.Participation;

import com.kdt.nbe13152team07.ChallengeResult.ExcludedReason;
import com.kdt.nbe13152team07.ChallengeResult.MyResultSummary;
import com.kdt.nbe13152team07.ChallengeResult.ResultResponse;
import com.kdt.nbe13152team07.ChallengeResult.ResultService;
import com.kdt.nbe13152team07.global.common.SliceResponse;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.global.security.LoginUser;
import com.kdt.nbe13152team07.payment.security.ApiKeyAuthFilter;
import com.kdt.nbe13152team07.user.entity.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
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

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ParticipationController 테스트.
 * 서비스 두 개(ParticipationService, ResultService)는 mock이다.
 * 포기 처리, 정산 결과 계산 같은 로직은 서비스 테스트 몫이고,
 * 여기서는 "로그인 사용자 id가 제대로 넘어가는지, 서비스 예외가 올바른 상태 코드로 바뀌는지,
 * 응답 JSON 모양이 맞는지"를 본다.
 */
@WebMvcTest(
        controllers = ParticipationController.class,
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
class ParticipationControllerTest {

    private static final long LOGIN_USER_ID = 1L;
    private static final OffsetDateTime KST_NOON =
            OffsetDateTime.of(2026, 12, 1, 12, 0, 0, 0, ZoneOffset.ofHours(9));

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ParticipationService participationService;

    @MockitoBean
    private ResultService resultService;

    // ===== 테스트용 헬퍼 =====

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


    private DashBoardResponse inProgressDashboard() {
        return new DashBoardResponse(
                7L,                              // roomId
                300_000,                         // budgetLimit
                120_000,                        // usedAmount
                30_000,                         // excludedAmount
                180_000,                        // remaining
                LocalDate.of(2026, 12, 1),       // startDate
                LocalDate.of(2026, 12, 31),      // endDate (마지막 날)
                10L,                              // remainingDays
                18_000L                         // dailyRecommended
        );
    }

    private DashBoardResponse notStartedDashboard() {
        return new DashBoardResponse(
                7L, 300_000, 0, 0, 300_000,
                LocalDate.of(2026, 12, 10), LocalDate.of(2027, 1, 9),
                null,                            // 시작 전이라 null
                null);
    }

    // =====================================================================
    // P1 대시보드
    // =====================================================================

    @Nested
    @DisplayName("GET /api/participations/dashboard")
    class Dashboard {

        @Test
        @DisplayName("진행 중이면 200, 응답 필드가 모두 채워진다")
        void inProgress() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(participationService.dashBoardResponse(LOGIN_USER_ID)).willReturn(inProgressDashboard());

            mockMvc.perform(get("/api/participations/dashboard"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.roomId").value(7))
                    .andExpect(jsonPath("$.budgetLimit").value(300000))
                    .andExpect(jsonPath("$.usedAmount").value(120000))
                    .andExpect(jsonPath("$.excludedAmount").value(30000))
                    .andExpect(jsonPath("$.remaining").value(180000))
                    .andExpect(jsonPath("$.startDate").value("2026-12-01"))
                    // DB의 exclusive 종료일이 아니라 "마지막 날"이 나가야 한다
                    .andExpect(jsonPath("$.endDate").value("2026-12-31"))
                    .andExpect(jsonPath("$.remainingDays").value(10))
                    .andExpect(jsonPath("$.dailyRecommended").value(18000));

            then(participationService).should().dashBoardResponse(LOGIN_USER_ID);
        }

        @Test
        @DisplayName("시작 전이면 에러가 아니라 200, remainingDays와 dailyRecommended만 비어 있다")
        void notStarted() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(participationService.dashBoardResponse(LOGIN_USER_ID)).willReturn(notStartedDashboard());

            mockMvc.perform(get("/api/participations/dashboard"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.roomId").value(7))
                    // doesNotExist()는 값이 null이거나 키가 아예 없을 때 둘 다 통과한다
                    .andExpect(jsonPath("$.remainingDays").doesNotExist())
                    .andExpect(jsonPath("$.dailyRecommended").doesNotExist());
        }

        @Test
        @DisplayName("진행 중인 참여가 없으면 404")
        void noActiveParticipation() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(participationService.dashBoardResponse(LOGIN_USER_ID))
                    .willThrow(new BusinessException(ErrorCode.PARTICIPATION_NOT_FOUND));

            mockMvc.perform(get("/api/participations/dashboard"))
                    .andExpect(status().isNotFound());
        }

        // =====================================================================
        // P2 챌린지 포기
        // =====================================================================

        @Nested
        @DisplayName("PUT /api/participations/give-up")
        class GiveUp {

            @Test
            @DisplayName("진행 중이면 포기 처리되고 200, 상태가 GIVEN_UP")
            void success() throws Exception {
                loginAs(LOGIN_USER_ID);

                ParticipationResponse response = new ParticipationResponse(
                        3L, 7L, ParticipationStatus.GIVEN_UP, KST_NOON.minusDays(5), KST_NOON, LocalDate.of(2026, 12, 8));
                given(participationService.giveUp(LOGIN_USER_ID)).willReturn(response);

                mockMvc.perform(put("/api/participations/give-up"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("GIVEN_UP"))
                        .andExpect(jsonPath("$.givenUpAt").value("2026-12-01T12:00:00+09:00"));

                then(participationService).should().giveUp(LOGIN_USER_ID);
            }

            @Test
            @DisplayName("방이 아직 시작 전이면 409")
            void roomNotStarted() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(participationService.giveUp(LOGIN_USER_ID))
                        .willThrow(new BusinessException(ErrorCode.ROOM_NOT_STARTED));

                mockMvc.perform(put("/api/participations/give-up"))
                        .andExpect(status().isConflict());
            }

            @Test
            @DisplayName("방이 진행 중이 아니면(정산 중·정산 완료) 409")
            void roomNotInProgress() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(participationService.giveUp(LOGIN_USER_ID))
                        .willThrow(new BusinessException(ErrorCode.ROOM_NOT_PROGRESS));

                mockMvc.perform(put("/api/participations/give-up"))
                        .andExpect(status().isConflict());
            }

            @Test
            @DisplayName("진행 중인 참여가 없으면 404")
            void noActiveParticipation() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(participationService.giveUp(LOGIN_USER_ID))
                        .willThrow(new BusinessException(ErrorCode.PARTICIPATION_NOT_FOUND));

                mockMvc.perform(put("/api/participations/give-up"))
                        .andExpect(status().isNotFound());
            }
        }

        // =====================================================================
        // [명세 외] 내 결과 목록
        // =====================================================================

        @Nested
        @DisplayName("GET /api/participations/me/results")
        class MyResults {

            private MyResultSummary rankedSummary() {
                return new MyResultSummary(3L, 7L, "12월 절약방", true, 2, 50_000, null, KST_NOON);
            }

            private MyResultSummary gaveUpSummary() {
                return new MyResultSummary(4L, 8L, "11월 절약방", false, null, -10_000,
                        ExcludedReason.GAVE_UP, KST_NOON.minusMonths(1));
            }

            @Test
            @DisplayName("결과 목록과 페이지 정보를 돌려준다, 기본 page=0 size=20")
            void success() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(resultService.findMyResults(LOGIN_USER_ID, 0, 20))
                        .willReturn(new SliceResponse<>(List.of(rankedSummary(), gaveUpSummary()), 0, 20, false));

                mockMvc.perform(get("/api/participations/me/results"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.content.length()").value(2))
                        // 반영자: 순위 있고 제외 사유 없음
                        .andExpect(jsonPath("$.content[0].participationId").value(3))
                        .andExpect(jsonPath("$.content[0].ranked").value(true))
                        .andExpect(jsonPath("$.content[0].rank").value(2))
                        .andExpect(jsonPath("$.content[0].excludedReason").doesNotExist())
                        .andExpect(jsonPath("$.content[0].settledAt").value("2026-12-01T12:00:00+09:00"))
                        // 제외자: 순위 없고 제외 사유 있음
                        .andExpect(jsonPath("$.content[1].ranked").value(false))
                        .andExpect(jsonPath("$.content[1].rank").doesNotExist())
                        .andExpect(jsonPath("$.content[1].excludedReason").value("GAVE_UP"))
                        .andExpect(jsonPath("$.page").value(0))
                        .andExpect(jsonPath("$.size").value(20))
                        .andExpect(jsonPath("$.hasNext").value(false));

                // 파라미터를 안 보냈으니 기본값으로 넘어가야 한다
                then(resultService).should().findMyResults(LOGIN_USER_ID, 0, 20);
            }

            @Test
            @DisplayName("page, size를 보내면 그대로 서비스에 넘긴다")
            void customPage() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(resultService.findMyResults(LOGIN_USER_ID, 1, 5))
                        .willReturn(new SliceResponse<>(List.of(), 1, 5, false));

                mockMvc.perform(get("/api/participations/me/results")
                                .param("page", "1")
                                .param("size", "5"))
                        .andExpect(status().isOk());

                then(resultService).should().findMyResults(LOGIN_USER_ID, 1, 5);
            }

            @Test
            @DisplayName("정산된 결과가 없으면 빈 목록으로 200")
            void empty() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(resultService.findMyResults(LOGIN_USER_ID, 0, 20))
                        .willReturn(new SliceResponse<>(List.of(), 0, 20, false));

                mockMvc.perform(get("/api/participations/me/results"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.content.length()").value(0));
            }
        }

        // =====================================================================
        // S1 결과 단건 조회
        // =====================================================================

        @Nested
        @DisplayName("GET /api/participations/me/results/{participationId}")
        class MyResult {

            private static final long PARTICIPATION_ID = 5L;   // 로그인 id(1)와 일부러 다른 값

            @Test
            @DisplayName("반영자면 200, 순위와 방 통계(group)가 나온다")
            void ranked() throws Exception {
                loginAs(LOGIN_USER_ID);
                ResultResponse response = new ResultResponse(
                        5L, 300_000, 250_000, 50_000, true, 2, 4, null,
                        new ResultResponse.Group(290_000, 200_000, 245_000, 247_500));
                given(resultService.getMyResultByParticipation(PARTICIPATION_ID, LOGIN_USER_ID)).willReturn(response);

                mockMvc.perform(get("/api/participations/me/results/{id}", PARTICIPATION_ID))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.roomId").value(5L))
                        .andExpect(jsonPath("$.usedAmount").value(250000))
                        .andExpect(jsonPath("$.savedAmount").value(50000))
                        .andExpect(jsonPath("$.ranked").value(true))
                        .andExpect(jsonPath("$.rank").value(2))
                        .andExpect(jsonPath("$.rankedCount").value(4))
                        .andExpect(jsonPath("$.excludedReason").doesNotExist())
                        .andExpect(jsonPath("$.group.maxUsed").value(290000))
                        .andExpect(jsonPath("$.group.medianUsed").value(247500));
            }

            @Test
            @DisplayName("파라미터 순서: (participationId, userId)로 넘긴다")
            void argumentOrder() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(resultService.getMyResultByParticipation(anyLong(), anyLong()))
                        .willReturn(new ResultResponse(7L, 300_000, 0, 0, false, null, 0,
                                ExcludedReason.GAVE_UP, new ResultResponse.Group(null, null, null, null)));

                mockMvc.perform(get("/api/participations/me/results/{id}", PARTICIPATION_ID))
                        .andExpect(status().isOk());

                then(resultService).should().getMyResultByParticipation(eq(PARTICIPATION_ID), eq(LOGIN_USER_ID));
            }

            @Test
            @DisplayName("제외자면 rank는 비어 있고 excludedReason이 나온다")
            void excluded() throws Exception {
                loginAs(LOGIN_USER_ID);
                ResultResponse response = new ResultResponse(
                        7L, 300_000, 320_000, -20_000, false, null, 0, ExcludedReason.OVER_BUDGET,
                        new ResultResponse.Group(null, null, null, null));   // 반영자 0명이면 group 값도 null
                given(resultService.getMyResultByParticipation(PARTICIPATION_ID, LOGIN_USER_ID)).willReturn(response);

                mockMvc.perform(get("/api/participations/me/results/{id}", PARTICIPATION_ID))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.ranked").value(false))
                        .andExpect(jsonPath("$.rank").doesNotExist())
                        .andExpect(jsonPath("$.excludedReason").value("OVER_BUDGET"))
                        .andExpect(jsonPath("$.group.maxUsed").doesNotExist());
            }

            @Test
            @DisplayName("남의 참여 id면 403")
            void othersParticipation() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(resultService.getMyResultByParticipation(PARTICIPATION_ID, LOGIN_USER_ID))
                        .willThrow(new BusinessException(ErrorCode.FORBIDDEN));

                mockMvc.perform(get("/api/participations/me/results/{id}", PARTICIPATION_ID))
                        .andExpect(status().isForbidden());
            }

            @Test
            @DisplayName("아직 정산 전이면 409")
            void notSettledYet() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(resultService.getMyResultByParticipation(PARTICIPATION_ID, LOGIN_USER_ID))
                        .willThrow(new BusinessException(ErrorCode.NOT_SETTLED_YET));

                mockMvc.perform(get("/api/participations/me/results/{id}", PARTICIPATION_ID))
                        .andExpect(status().isConflict());
            }

            @Test
            @DisplayName("없는 참여 id면 404")
            void notFound() throws Exception {
                loginAs(LOGIN_USER_ID);
                given(resultService.getMyResultByParticipation(999L, LOGIN_USER_ID))
                        .willThrow(new BusinessException(ErrorCode.PARTICIPATION_NOT_FOUND));

                mockMvc.perform(get("/api/participations/me/results/{id}", 999L))
                        .andExpect(status().isNotFound());
            }

            /*
             * 주의: 실패할 수 있다. 숫자가 아닌 경로 변수는 MethodArgumentTypeMismatchException이고,
             * GlobalExceptionHandler가 처리하지 않으면 500이 나간다. (Expense 테스트의 page=abc와 같은 원인)
             */
            @Test
            @DisplayName("participationId가 숫자가 아니면 400")
            void notNumber() throws Exception {
                loginAs(LOGIN_USER_ID);

                mockMvc.perform(get("/api/participations/me/results/abc"))
                        .andExpect(status().isBadRequest());

                then(resultService).should(never()).getMyResultByParticipation(anyLong(), anyLong());
            }
        }
    }
}