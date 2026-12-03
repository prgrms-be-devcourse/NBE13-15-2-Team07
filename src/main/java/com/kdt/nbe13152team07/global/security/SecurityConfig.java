package com.kdt.nbe13152team07.global.security;

import com.kdt.nbe13152team07.global.security.oauth.CustomOAuth2UserService;
import com.kdt.nbe13152team07.global.security.oauth.OAuth2FailureHandler;
import com.kdt.nbe13152team07.global.security.oauth.OAuth2SuccessHandler;
import com.kdt.nbe13152team07.payment.security.ApiKeyAuthFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.savedrequest.NullRequestCache;

// Spring Security 전체 규칙 : 경로별 접근 권한, CORS, 세션 및 CSRF 끄기, JWT 필터, 401·403 응답 담당 지정
// 체인 2개 : @Order(1) 카카오 로그인 / @Order(2) 나머지
// 나눈 이유 : oauth2Login은 state를 세션에 저장해야 하는데 API 체인은 세션을 안 씀
@Configuration
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtProvider jwtProvider;                          // JWT 필터를 만들 때 넘김
    private final JwtEntryPoint jwtEntryPoint;                      // 401 담당 (인증 없음, 만료, 위조)
    private final JwtAccessDeniedHandler jwtAccessDeniedHandler;    // 403 담당 (role 부족)
    private final ApiKeyAuthFilter apiKeyAuthFilter;                // 결제 서버 API 키 검사
    private final CustomOAuth2UserService customOAuth2UserService;  // 카카오 회원 찾기, 가입
    private final OAuth2SuccessHandler oAuth2SuccessHandler;        // 로그인 성공 : 토큰 발급, 쿠키, 리다이렉트
    private final OAuth2FailureHandler oAuth2FailureHandler;        // 로그인 실패 : 실패 페이지로 리다이렉트

    // 카카오 로그인 전용 체인 (좁은 체인을 먼저 둬야 API 체인이 가로채지 않기 때문에 가장 먼저 배치)
    // Order(1) : 제일 먼저 검사
    @Bean
    @Order(1)
    public SecurityFilterChain oauthFilterChain(HttpSecurity http) throws Exception {

        http
                // 이 두 경로만 이 체인이 처리
                .securityMatcher("/oauth2/**", "/login/oauth2/**")

                // 콜백은 카카오가 보내는 GET이라 CSRF 대상이 아님 (위조 방지는 state가 담당)
                .csrf(AbstractHttpConfigurer::disable)
                // state, PKCE를 세션에 저장해야 해서 필요할 때만 세션 사용 (이 체인에만 적용, 핸들러에서는 삭제)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)

                // 로그인 전 단계라 전부 허용
                .authorizeHttpRequests(auth ->
                        auth.anyRequest().permitAll())

                .oauth2Login(oauth ->
                        // 카카오 사용자 정보를 받은 뒤 CustomOAuth2UserService로 회원 처리
                        oauth.userInfoEndpoint(userInfo ->
                                userInfo.userService(customOAuth2UserService))
                                // 성공 : 토큰 발급, 쿠키, 리다이렉트 / 실패 : 실패 페이지로 리다이렉트
                                .successHandler(oAuth2SuccessHandler)
                                .failureHandler(oAuth2FailureHandler)
                );

        return http.build();

    }

    // API 요청에 적용되는 보안 filterChain
    @Bean       // -> OAuth 체인에 안 걸린 나머지 모든 요청에 적용
    @Order(2)
    public SecurityFilterChain apiFilterChain(HttpSecurity http) throws Exception {

        // http : 규칙을 쌓는 도구
        http
                // CORS 처리 -> CorsConfig의 corsConfigurationSource 빈 사용
                .cors(Customizer.withDefaults())
                // 쓰지 않는 기본 기능 끄기

                // 토큰을 헤더로 보내기 때문에 CSRF 대상이 아님
                .csrf(AbstractHttpConfigurer::disable)
                // 세션 안 씀 -> 서버가 로그인 상태를 기억하지 않고 매 요청 토큰으로 확인
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // "로그인 후 원래 페이지로" 기능용 요청 저장 안 함 (세션 생성 방지)
                .requestCache(cache ->
                        cache.requestCache(new NullRequestCache()))
                // 아이디, 비밀번호 로그인 페이지 없음
                .formLogin(AbstractHttpConfigurer::disable)
                // 브라우저 팝업 로그인 없음
                .httpBasic(AbstractHttpConfigurer::disable)
                // 기본 /logout 끄기 -> API로 구현
                .logout(AbstractHttpConfigurer::disable)

                // 거절 응답 담당 : 인증 없음 -> JwtEntryPoint(401), 역할 부족 -> JwtAccessDeniedHandler(403)
                .exceptionHandling(exception ->
                        exception.authenticationEntryPoint(jwtEntryPoint)   // 이거 안 하면 카카오 로그인 페이지로 302 리다이렉트됨
                        .accessDeniedHandler(jwtAccessDeniedHandler))       // 이거 안 하면 Spring 기본 오류 형식으로 나감

                // JWT 필터를 기본 로그인 필터 자리 앞에 넣음 -> 경로 규칙 검사 전에 LoginUser가 들어가 있어야 하기 때문에
                // @Component가 없어서 여기서 new로 생성
                .addFilterBefore(new JwtAuthenticationFilter(jwtProvider),
                        UsernamePasswordAuthenticationFilter.class)

                // 결제 서버 API 키 필터 : /api/external/**만 검사, 키가 틀리면 필터가 직접 401(INVALID_API_KEY) 응답
                .addFilterBefore(apiKeyAuthFilter,
                        UsernamePasswordAuthenticationFilter.class)

                // 경로 규칙 : 위에서부터 검사해서 처음 맞는 규칙 하나만 적용
                // * : 한 단계만, ** : 여러 단계 전부
                .authorizeHttpRequests(auth -> auth
                        // Spring 오류 처리 경로 열어야 함 (막으면 원래 오류가 401로 바뀜)
                        .requestMatchers("/error").permitAll()
                        // 정적 웹 페이지와 리소스 (GET만 공개)
                        .requestMatchers(HttpMethod.GET, "/", "/*.html", "/css/**", "/js/**", "/images/**", "/favicon.ico").permitAll()
                        // 토큰 재발급(access가 만료된 상태에서 부르니 열어야 함)
                        .requestMatchers(HttpMethod.POST, "/api/auth/refresh", "/api/dev/login").permitAll()
                        // 방 만들기 선택지, 방 목록, 방 상세는 조회만 공개
                        .requestMatchers(HttpMethod.GET, "/api/rooms/options", "/api/rooms", "/api/rooms/*").permitAll()
                        // 카테고리 목록
                        .requestMatchers(HttpMethod.GET, "/api/categories").permitAll()
                        // 결제 서버가 보내는 결제, 취소 요청
                        .requestMatchers("/api/external/**").hasRole("PAYMENT_SERVER")
                        // 관리자만
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        // 나머지는 로그인 필요
                        .anyRequest().authenticated()
                );

        // 쌓은 설정으로 filter chain을 만들어 반환
        return http.build();

    }

}
