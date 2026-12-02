package com.kdt.nbe13152team07.global.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

// refresh 토큰 쿠키 만들기 및 삭제
// 속성 -> HttpOnly, Secure(yaml), SameSite(yaml), Path=/api/auth, Max-Age=refresh 유효기간
@Component
public class RefreshTokenCookie {

    // 쿠키 이름 (public인 이유 -> Controller의 @CookieValue에서 같은 상수로 읽어 쓰는 이름과 읽는 이름이 일치할 수 있도록 하기 위함)
    public static final String NAME = "refresh_token";
    // 쿠키 전송 경로 -> /api/auth로 시작하는 요청에만 브라우저가 자동으로 실음
    private static final String PATH = "/api/auth";

    private final boolean secure;       // HTTPS에서만 전송 여부
    private final String sameSite;      // 다른 사이트발 요청에 쿠키를 실을지
    private final Duration maxAge;      // 쿠키 수명

    // @Value를 생성자 매개변수에 붙여야 해서 직접 작성 (@RequiredArgsConstructor는 @Value를 옮겨 주지 않음)
    public RefreshTokenCookie(
        @Value("${app.cookie.secure}") boolean secure,      // yaml -> app.cookie.secure
        @Value("${app.cookie.same-site}") String sameSite,  // yaml -> app.cookie.same-site
        JwtProvider jwtProvider                             // refresh 유효기간을 꺼내기 위해
    ) {
        this.secure = secure;
        this.sameSite = sameSite;
        this.maxAge = jwtProvider.getRefreshTokenValidity();    // 쿠키 수명 = refresh 유효기간
    }

    // refresh 쿠키 생성
    public ResponseCookie create(String refreshToken) {
        return build(refreshToken, maxAge);
    }

    // refresh 쿠키 삭제 -> 빈 값 + Max-Age=0을 보내면 브라우저가 같은 이름과 Path의 쿠키를 즉시 삭제
    // 브라우저에서만 삭제 -> 서버 쪽 토큰 삭제는 Redis 삭제로 AuthService.logout이 담당
    public ResponseCookie delete() {
        return build("", Duration.ZERO);
    }

    // 쿠키 만드는 곳을 하나로 -> create, delete의 refresh 토큰 속성이 어긋나지 않음
    // 매개변수 maxAge가 필드 maxAge보다 우선 (create -> 14일, delete -> 0)
    private ResponseCookie build(String value, Duration maxAge) {

        return ResponseCookie.from(NAME, value)
                .httpOnly(true)         // JS로 읽기 불가 -> XSS로 refresh 탈취 방지
                .secure(secure)         // HTTPS에서만 전송 여부 (yaml)
                .sameSite(sameSite)     // 다른 사이트발 POST, fetch에는 안 실림 (yaml -> Lax)
                .path(PATH)             // /api/auth 요청에만 전송
                .maxAge(maxAge)         // 수명 (create 14일, delete 0)
                .build();               // 쿠키 객체 완성, toString()이 Set-Cookie 헤더 값 문자열이 됨

    }

}
