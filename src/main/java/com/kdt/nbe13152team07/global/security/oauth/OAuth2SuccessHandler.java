package com.kdt.nbe13152team07.global.security.oauth;

import com.kdt.nbe13152team07.global.security.RefreshTokenCookie;
import com.kdt.nbe13152team07.user.dto.IssuedTokens;
import com.kdt.nbe13152team07.user.service.AuthService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

// 카카오 로그인 성공
// JWT 발급 -> refresh 쿠키 -> 세션 삭제 -> 프론트로 리다이렉트
// access는 URL에 넣지 않음 -> 브라우저 기록, 로그, Referer 노출 방지
// AuthenticationSuccessHandler -> 로그인 성공 직후 Spring이 호출
@Component
public class OAuth2SuccessHandler implements AuthenticationSuccessHandler {

    private final AuthService authService;
    private final RefreshTokenCookie refreshTokenCookie;
    private final String successRedirectUri;

    // @Value를 사용해야 해서 생성자 직접 작성
    public OAuth2SuccessHandler(
            AuthService authService,
            RefreshTokenCookie refreshTokenCookie,
            @Value("${app.oauth2.success-redirect-uri}") String successRedirectUri)
    {
        this.authService = authService;
        this.refreshTokenCookie = refreshTokenCookie;
        this.successRedirectUri = successRedirectUri;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {

        // CustomOAuth2UserService가 돌려준 객체가 그대로 principal이라서 형변환으로 처리
        KakaoOAuth2User principal = (KakaoOAuth2User) authentication.getPrincipal();

        // 토큰 발급
        IssuedTokens tokens = authService.issueTokens(principal.getUserId(), principal.getRole());

        response.addHeader(HttpHeaders.SET_COOKIE, refreshTokenCookie.create(tokens.refreshToken()).toString());

        // 세션 삭제
        HttpSession session = request.getSession(false);

        if (session != null) {
            session.invalidate();
        }

        // 프론트 콜백 페이지로 이동
        response.sendRedirect(successRedirectUri);

    }

}
