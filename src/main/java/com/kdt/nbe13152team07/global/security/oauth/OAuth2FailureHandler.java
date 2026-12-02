package com.kdt.nbe13152team07.global.security.oauth;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

// 카카오 로그인 실패
// 원인은 서버 로그에만 남기고 프론트 실패 페이지로 리다이렉트
@Slf4j
@Component
public class OAuth2FailureHandler implements AuthenticationFailureHandler {

    private final String failureRedirectUri;

    public OAuth2FailureHandler(
            @Value("${app.oauth2.failure-redirect-uri}") String failureRedirectUri
    ) {
        this.failureRedirectUri = failureRedirectUri;
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException exception) throws IOException, ServletException {

        // 원인을 서버 로그에 남김
        log.warn("카카오 로그인 실패: {}", exception.getMessage());

        // 로그인 중 만든 세션 삭제
        HttpSession session = request.getSession(false);

        if (session != null) {
            session.invalidate();
        }

        // 프론트 실패 페이지로 이동 (원인은 붙이지 않음)
        response.sendRedirect(failureRedirectUri);

    }

}
