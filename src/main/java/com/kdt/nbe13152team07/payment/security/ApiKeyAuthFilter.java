package com.kdt.nbe13152team07.payment.security;

import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.global.error.ErrorResponse;
import com.kdt.nbe13152team07.payment.config.PaymentProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

// F27 서버 간 인증: /api/external/** 요청은 X-API-KEY가 설정값과 같아야 통과
@Component
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-API-KEY";
    public static final String ROLE = "ROLE_PAYMENT_SERVER";
    private static final String EXTERNAL_PREFIX = "/api/external/";

    private final byte[] expectedKey;
    private final ObjectMapper objectMapper;

    public ApiKeyAuthFilter(PaymentProperties properties, ObjectMapper objectMapper) {
        this.expectedKey = properties.apiKey().getBytes(StandardCharsets.UTF_8);
        this.objectMapper = objectMapper;
    }

    // /api/external/** 가 아니면 이 필터를 건너뜀 (사용자 API는 JWT 필터 담당)
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(EXTERNAL_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String given = request.getHeader(HEADER);

        if (!matches(given)) {
            writeError(response, ErrorCode.INVALID_API_KEY);
            return;   // 다음 필터·컨트롤러로 넘기지 않음
        }

        // 통과한 요청은 "결제 서버"로 인증된 상태로 표시 → SecurityConfig에서 hasRole로 막을 수 있음
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                "payment-server", null, List.of(new SimpleGrantedAuthority(ROLE)));
        SecurityContextHolder.getContext().setAuthentication(auth);

        chain.doFilter(request, response);
    }

    // equals 대신 MessageDigest.isEqual: 글자가 어디서 달라지든 비교 시간이 같아서
    // 응답 시간 차이로 키를 한 글자씩 알아내는 공격(타이밍 공격)을 막음
    private boolean matches(String given) {
        if (given == null || given.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), expectedKey);
    }

    // 필터는 컨트롤러 밖이라 GlobalExceptionHandler가 못 잡음 → ErrorResponse를 직접 써서 응답
    private void writeError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(ErrorResponse.of(errorCode)));
    }
}
