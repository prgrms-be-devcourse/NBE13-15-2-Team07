package com.kdt.nbe13152team07.user.controller;

import com.kdt.nbe13152team07.global.security.LoginUser;
import com.kdt.nbe13152team07.global.security.RefreshTokenCookie;
import com.kdt.nbe13152team07.user.dto.IssuedTokens;
import com.kdt.nbe13152team07.user.dto.TokenResponse;
import com.kdt.nbe13152team07.user.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookie refreshTokenCookie;

    @PostMapping("/refresh")
    public ResponseEntity<TokenResponse> reissue(
            @CookieValue(name = RefreshTokenCookie.NAME, required = false) String refreshToken
    ) {

        IssuedTokens tokens = authService.reissue(refreshToken);

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.create(tokens.refreshToken()).toString())
                .body(TokenResponse.from(tokens));

    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal LoginUser loginUser) {

        authService.logout(loginUser.userId());

        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.delete().toString())
                .build();

    }

}
