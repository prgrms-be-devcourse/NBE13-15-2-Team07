package com.kdt.nbe13152team07.paymentLink;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.global.security.LoginUser;
import com.kdt.nbe13152team07.payment.client.MockPayAccountClient;
import com.kdt.nbe13152team07.user.entity.Role;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PaymentLinkControllerTest {

    private static final String NUM = "123456789012345678901234";
    private static final String OTHER_NUM = "999999999999999999999999";

    @Autowired MockMvc mockMvc;
    @Autowired UserRepository userRepository;
    // 결제 서버(Mock_Pay)를 실제로 부르지 않고, 통장이 있는지 여부를 테스트가 정한다
    @MockitoBean MockPayAccountClient mockPayAccountClient;

    Long userId;
    Long otherUserId;

    @BeforeEach
    void setUp() {
        given(mockPayAccountClient.exists(anyString())).willReturn(true);   // 기본: 결제 서버에 있는 통장
        // 로컬 DB에 남아 있는 다른 회원(예: 닉네임 '테스터2')과 겹치지 않게 매번 다른 값 사용
        String suffix = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000));
        userId = userRepository.save(
                User.create("link1_" + suffix, "링크" + suffix + "A", null, LocalDateTime.now())).getId();
        otherUserId = userRepository.save(
                User.create("link2_" + suffix, "링크" + suffix + "B", null, LocalDateTime.now())).getId();
    }

    // 가짜 로그인: 이 요청을 보낸 사람은 id번 회원
    private RequestPostProcessor loginAs(Long id) {
        LoginUser loginUser = new LoginUser(id, Role.USER);
        return authentication(new UsernamePasswordAuthenticationToken(loginUser, null, List.of()));
    }

    private String body(String fintechUseNum) {
        return "{\"fintechUseNum\":\"" + fintechUseNum + "\"}";
    }

    private void link(Long id, String num) throws Exception {
        mockMvc.perform(post("/api/payment-links").with(loginAs(id)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body(num)))
                .andExpect(status().isCreated());
    }

    @Test
    void 처음_연결하면_201() throws Exception {
        mockMvc.perform(post("/api/payment-links").with(loginAs(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body(NUM)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fintechUseNum").value(NUM));
    }

    @Test
    void 이미_연결돼_있으면_409() throws Exception {
        link(userId, NUM);

        mockMvc.perform(post("/api/payment-links").with(loginAs(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body(OTHER_NUM)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_LINKED"));
    }

    @Test
    void 다른_사람이_쓰는_번호면_409() throws Exception {
        link(otherUserId, NUM);

        mockMvc.perform(post("/api/payment-links").with(loginAs(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body(NUM)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FINTECH_NUM_IN_USE"));
    }

    @Test
    void 결제_서버에_없는_번호면_404_연결되지_않는다() throws Exception {
        given(mockPayAccountClient.exists(NUM)).willReturn(false);

        mockMvc.perform(post("/api/payment-links").with(loginAs(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body(NUM)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FINTECH_ACCOUNT_NOT_FOUND"));

        mockMvc.perform(get("/api/payment-links/me").with(loginAs(userId)))
                .andExpect(status().isNotFound());   // 연결 기록이 남지 않음
    }

    @Test
    void 결제_서버를_확인할_수_없으면_503_연결되지_않는다() throws Exception {
        given(mockPayAccountClient.exists(NUM))
                .willThrow(new BusinessException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE));

        mockMvc.perform(post("/api/payment-links").with(loginAs(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body(NUM)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PAYMENT_PROVIDER_UNAVAILABLE"));
    }

    @Test
    void 번호가_24자리가_아니면_400() throws Exception {
        mockMvc.perform(post("/api/payment-links").with(loginAs(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body("1234")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 연결_후_조회하면_200() throws Exception {
        link(userId, NUM);

        mockMvc.perform(get("/api/payment-links/me").with(loginAs(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fintechUseNum").value(NUM));
    }

    @Test
    void 해제하면_204_이후_조회와_해제는_404() throws Exception {
        link(userId, NUM);

        mockMvc.perform(delete("/api/payment-links/me").with(loginAs(userId)).with(csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/payment-links/me").with(loginAs(userId)))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/payment-links/me").with(loginAs(userId)).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void 해제_후_다시_연결하면_201() throws Exception {
        link(userId, NUM);
        mockMvc.perform(delete("/api/payment-links/me").with(loginAs(userId)).with(csrf()))
                .andExpect(status().isNoContent());

        link(userId, OTHER_NUM);

        mockMvc.perform(get("/api/payment-links/me").with(loginAs(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fintechUseNum").value(OTHER_NUM));
    }

    @Test
    void 다른_사람이_해제한_번호는_연결할_수_있다_201() throws Exception {
        // 재가입하면 새 user id가 생기므로 "다른 사용자"와 같은 상황
        link(otherUserId, NUM);
        mockMvc.perform(delete("/api/payment-links/me").with(loginAs(otherUserId)).with(csrf()))
                .andExpect(status().isNoContent());

        link(userId, NUM);

        mockMvc.perform(get("/api/payment-links/me").with(loginAs(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fintechUseNum").value(NUM));
    }
}