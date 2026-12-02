package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.ChallengeResult.RankingEntry;
import com.kdt.nbe13152team07.ChallengeResult.ResultService;
import com.kdt.nbe13152team07.global.common.PageResponse;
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

import java.util.List;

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
 * RoomController 중 S2 랭킹 조회(getRanking)만 테스트한다.
 * 멤버 확인, 정산 여부 확인, 순위 계산은 ResultService(mock)의 몫이고,
 * 여기서는 파라미터 전달, 예외 → 상태 코드 변환, 응답 JSON 모양을 본다.
 */
@WebMvcTest(
        controllers = RoomController.class,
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
class RoomRankingControllerTest {

    private static final long LOGIN_USER_ID = 1L;
    private static final long ROOM_ID = 7L;   // 로그인 id(1)와 일부러 다른 값

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ResultService resultService;

    @MockitoBean
    private RoomService roomService;

    @MockitoBean
    private RoomLockFacade roomLockFacade;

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

    /**
     * 동점이 있는 랭킹: 1, 2, 2, 4 (같은 절약액은 같은 순위, 다음 순위는 실제 위치)
     */
    private PageResponse<RankingEntry> rankingWithTie() {
        return new PageResponse<>(
                List.of(
                        new RankingEntry(1, "아끼는곰", 88_000, false),
                        new RankingEntry(2, "절약왕", 50_000, true),    // 로그인 사용자
                        new RankingEntry(2, "짠돌이", 50_000, false),
                        new RankingEntry(4, "티끌모아", 10_000, false)
                ),
                0, 20, 4L, 1);
    }

    // ===== 성공 =====

    @Nested
    @DisplayName("GET /api/rooms/{roomId}/ranking 성공")
    class Success {

        @Test
        @DisplayName("랭킹 목록과 페이지 정보를 돌려준다 (동점은 같은 순위)")
        void responseShape() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(resultService.getRanking(ROOM_ID, LOGIN_USER_ID, 0, 20)).willReturn(rankingWithTie());

            mockMvc.perform(get("/api/rooms/{roomId}/ranking", ROOM_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(4))
                    .andExpect(jsonPath("$.content[0].rank").value(1))
                    .andExpect(jsonPath("$.content[0].nickname").value("아끼는곰"))
                    .andExpect(jsonPath("$.content[0].savedAmount").value(88000))
                    // 동점 처리: 2, 2 다음은 3이 아니라 4
                    .andExpect(jsonPath("$.content[1].rank").value(2))
                    .andExpect(jsonPath("$.content[2].rank").value(2))
                    .andExpect(jsonPath("$.content[3].rank").value(4))
                    // 내 행 표시 (아래 주의 참고)
                    .andExpect(jsonPath("$.content[1].isMe").value(true))
                    .andExpect(jsonPath("$.content[0].isMe").value(false))
                    // PageResponse는 Slice와 달리 전체 개수, 전체 페이지 수가 있다
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(20))
                    .andExpect(jsonPath("$.totalElements").value(4))
                    .andExpect(jsonPath("$.totalPages").value(1));
        }

        @Test
        @DisplayName("다른 참여자의 사용 금액·지출 내역은 응답에 없다 (개인정보)")
        void noPrivateFields() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(resultService.getRanking(ROOM_ID, LOGIN_USER_ID, 0, 20)).willReturn(rankingWithTie());

            mockMvc.perform(get("/api/rooms/{roomId}/ranking", ROOM_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].usedAmount").doesNotExist())
                    .andExpect(jsonPath("$.content[0].userId").doesNotExist())
                    .andExpect(jsonPath("$.content[0].expenses").doesNotExist());
        }

        @Test
        @DisplayName("파라미터 순서: (roomId, userId, page, size)로 넘기고, 기본값은 0, 20")
        void argumentOrderAndDefaults() throws Exception {
            // roomId와 userId가 둘 다 Long이라 순서가 바뀌어도 컴파일 에러가 안 난다
            loginAs(LOGIN_USER_ID);
            given(resultService.getRanking(anyLong(), anyLong(), anyInt(), anyInt()))
                    .willReturn(rankingWithTie());

            mockMvc.perform(get("/api/rooms/{roomId}/ranking", ROOM_ID))
                    .andExpect(status().isOk());

            then(resultService).should().getRanking(eq(ROOM_ID), eq(LOGIN_USER_ID), eq(0), eq(20));
        }

        @Test
        @DisplayName("page, size를 보내면 그대로 서비스에 넘긴다")
        void customPage() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(resultService.getRanking(ROOM_ID, LOGIN_USER_ID, 1, 2))
                    .willReturn(new PageResponse<>(List.of(), 1, 2, 4L, 2));

            mockMvc.perform(get("/api/rooms/{roomId}/ranking", ROOM_ID)
                            .param("page", "1")
                            .param("size", "2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(1))
                    .andExpect(jsonPath("$.totalPages").value(2));

            then(resultService).should().getRanking(ROOM_ID, LOGIN_USER_ID, 1, 2);
        }

        @Test
        @DisplayName("반영자가 0명이면(전원 제외) 빈 목록으로 200")
        void empty() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(resultService.getRanking(ROOM_ID, LOGIN_USER_ID, 0, 20))
                    .willReturn(new PageResponse<>(List.of(), 0, 20, 0L, 0));

            mockMvc.perform(get("/api/rooms/{roomId}/ranking", ROOM_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(0))
                    .andExpect(jsonPath("$.totalElements").value(0));
        }
    }

    // ===== 실패 =====

    @Nested
    @DisplayName("GET /api/rooms/{roomId}/ranking 실패")
    class Failure {

        @Test
        @DisplayName("방 참여자가 아니면 403")
        void notMember() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(resultService.getRanking(ROOM_ID, LOGIN_USER_ID, 0, 20))
                    .willThrow(new BusinessException(ErrorCode.NOT_ROOM_MEMBER));

            mockMvc.perform(get("/api/rooms/{roomId}/ranking", ROOM_ID))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("아직 정산 전이면 409")
        void notSettledYet() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(resultService.getRanking(ROOM_ID, LOGIN_USER_ID, 0, 20))
                    .willThrow(new BusinessException(ErrorCode.NOT_SETTLED_YET));

            mockMvc.perform(get("/api/rooms/{roomId}/ranking", ROOM_ID))
                    .andExpect(status().isConflict());
        }

        @Test
        @DisplayName("없는 방이면 404")
        void roomNotFound() throws Exception {
            loginAs(LOGIN_USER_ID);
            given(resultService.getRanking(999L, LOGIN_USER_ID, 0, 20))
                    .willThrow(new BusinessException(ErrorCode.ROOM_NOT_FOUND));   // TODO: ErrorCode 이름 맞추기

            mockMvc.perform(get("/api/rooms/{roomId}/ranking", 999L))
                    .andExpect(status().isNotFound());
        }

        /*
         * 주의: 실패할 수 있다. 숫자가 아닌 경로 변수는 MethodArgumentTypeMismatchException이고,
         * GlobalExceptionHandler가 처리하지 않으면 500이 나간다. (다른 테스트의 abc 케이스와 같은 원인)
         */
        @Test
        @DisplayName("roomId가 숫자가 아니면 400")
        void roomIdNotNumber() throws Exception {
            loginAs(LOGIN_USER_ID);

            mockMvc.perform(get("/api/rooms/abc/ranking"))
                    .andExpect(status().isBadRequest());

            then(resultService).should(never()).getRanking(anyLong(), anyLong(), anyInt(), anyInt());
        }
    }
}
