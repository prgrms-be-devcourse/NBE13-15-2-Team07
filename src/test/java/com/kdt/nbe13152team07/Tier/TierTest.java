package com.kdt.nbe13152team07.Tier;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.global.security.LoginUser;
import com.kdt.nbe13152team07.global.security.RefreshTokenCookie;
import com.kdt.nbe13152team07.payment.security.ApiKeyAuthFilter;
import com.kdt.nbe13152team07.user.controller.UserController;
import com.kdt.nbe13152team07.user.dto.TierResponse;
import com.kdt.nbe13152team07.user.entity.Role;
import com.kdt.nbe13152team07.user.entity.Tier;
import com.kdt.nbe13152team07.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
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

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * UserController 중 내 티어 조회(getTier)만 테스트한다.
 * 점수 → 티어 계산은 Tier enum과 UserService의 몫이라 여기서는
 * "로그인 사용자 id로 조회하는지, 응답 JSON 모양이 맞는지, 예외가 올바른 상태 코드로 바뀌는지"만 본다.
 */
@WebMvcTest(
        controllers = UserController.class,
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
class TierTest {

    private static final long LOGIN_USER_ID = 1L;
    private static final String URL = "/api/users/me/Tier";   // 컨트롤러 매핑을 소문자 "/tier"로 바꾼다는 전제

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserService userService;

    // 티어 조회에선 안 쓰지만 UserController 생성자가 요구하므로 빈이 있어야 한다
    @MockitoBean
    private RefreshTokenCookie refreshTokenCookie;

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

    @Test
    @DisplayName("내 점수와 티어를 200으로 돌려준다")
    void success() throws Exception {
        loginAs(LOGIN_USER_ID);
        given(userService.findTier(LOGIN_USER_ID)).willReturn(new TierResponse(95, Tier.GOLD));

        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(95))
                // enum은 이름 그대로 문자열로 나간다
                .andExpect(jsonPath("$.Tier").value("GOLD"));
    }

    @Test
    @DisplayName("점수가 0인 새 사용자는 BRONZE")
    void newUser() throws Exception {
        loginAs(LOGIN_USER_ID);
        given(userService.findTier(LOGIN_USER_ID)).willReturn(new TierResponse(0, Tier.BRONZE));

        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(0))
                .andExpect(jsonPath("$.Tier").value("BRONZE"));
    }

    @Test
    @DisplayName("URL로 id를 받지 않고, 로그인 사용자 id로만 조회한다")
    void usesLoginUserId() throws Exception {
        loginAs(42L);   // 다른 id로 로그인
        given(userService.findTier(anyLong())).willReturn(new TierResponse(10, Tier.BRONZE));

        mockMvc.perform(get(URL)
                        .param("userId", "1"))   // 남의 id를 붙여보는 시도
                .andExpect(status().isOk());

        then(userService).should().findTier(42L);
    }

    @Test
    @DisplayName("사용자가 없으면 404")
    void userNotFound() throws Exception {
        loginAs(LOGIN_USER_ID);
        given(userService.findTier(LOGIN_USER_ID))
                .willThrow(new BusinessException(ErrorCode.USER_NOT_FOUND));

        mockMvc.perform(get(URL))
                .andExpect(status().isNotFound());   // TODO: ErrorCode 상태 코드에 맞추기
    }
}