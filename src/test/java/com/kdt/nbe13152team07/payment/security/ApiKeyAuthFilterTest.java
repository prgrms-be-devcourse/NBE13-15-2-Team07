package com.kdt.nbe13152team07.payment.security;

import com.kdt.nbe13152team07.payment.config.PaymentProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ApiKeyAuthFilter 단위 테스트 (F27 서버 간 인증)
 * - 스프링을 띄우지 않고 필터만 직접 실행: 가짜 요청·응답·체인(MockHttpServletRequest 등)을 사용
 * - filter.doFilter(...)로 호출해야 OncePerRequestFilter가 shouldNotFilter까지 확인함
 * - 체인이 호출됐는지는 chain.getRequest()가 null인지로 판단 (호출되면 요청이 담김)
 */
class ApiKeyAuthFilterTest {

    private static final String API_KEY = "test-payment-api-key";
    private static final String EXTERNAL_URI = "/api/external/payments";

    private ApiKeyAuthFilter filter;
    private MockHttpServletResponse response;
    private MockFilterChain chain;

    @BeforeEach
    void setUp() {
        filter = new ApiKeyAuthFilter(new PaymentProperties(API_KEY), JsonMapper.builder().build());
        response = new MockHttpServletResponse();
        chain = new MockFilterChain();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        // 다른 테스트에 인증 정보가 남지 않게 비움
        SecurityContextHolder.clearContext();
    }

    private MockHttpServletRequest request(String uri, String apiKey) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        if (apiKey != null) {
            request.addHeader(ApiKeyAuthFilter.HEADER, apiKey);
        }
        return request;
    }

    @Test
    void 올바른_키면_통과하고_결제서버_권한으로_인증된다() throws Exception {
        filter.doFilter(request(EXTERNAL_URI, API_KEY), response, chain);

        // 다음 단계(컨트롤러)로 넘어감
        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);

        // SecurityConfig의 hasRole("PAYMENT_SERVER")를 통과할 수 있는 인증 정보가 들어감
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo("payment-server");
        assertThat(auth.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly(ApiKeyAuthFilter.ROLE);
    }

    @Test
    void 키_헤더가_없으면_401_INVALID_API_KEY() throws Exception {
        filter.doFilter(request(EXTERNAL_URI, null), response, chain);

        assertUnauthorized();
    }

    @Test
    void 키가_틀리면_401_INVALID_API_KEY() throws Exception {
        filter.doFilter(request(EXTERNAL_URI, "wrong-key"), response, chain);

        assertUnauthorized();
    }

    @Test
    void 키가_빈_문자열이면_401_INVALID_API_KEY() throws Exception {
        filter.doFilter(request(EXTERNAL_URI, "   "), response, chain);

        assertUnauthorized();
    }

    @Test
    void 키의_앞부분만_같아도_401_INVALID_API_KEY() throws Exception {
        // 길이가 다른 키도 확실히 거절되는지 (MessageDigest.isEqual은 길이가 다르면 false)
        filter.doFilter(request(EXTERNAL_URI, API_KEY.substring(0, 5)), response, chain);

        assertUnauthorized();
    }

    @Test
    void X2_취소_주소도_같은_규칙으로_검사한다() throws Exception {
        filter.doFilter(request("/api/external/payments/tx_001/cancel", "wrong-key"), response, chain);

        assertUnauthorized();
    }

    @Test
    void 외부_API가_아닌_주소는_키_없이도_필터를_건너뛴다() throws Exception {
        // 사용자 API는 JWT 필터 담당 → 이 필터는 검사도, 인증 표시도 하지 않음
        filter.doFilter(request("/api/payment-links", null), response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    // 401 + 팀 공통 ErrorResponse(JSON) + 컨트롤러로 안 넘어감 + 인증 정보 없음
    private void assertUnauthorized() throws Exception {
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString()).contains("\"code\":\"INVALID_API_KEY\"");
        assertThat(chain.getRequest()).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
