package com.kdt.nbe13152team07.Category;

import com.kdt.nbe13152team07.Categories.*;
import com.kdt.nbe13152team07.global.error.BusinessException;   // TODO: 실제 패키지로 맞추기
import com.kdt.nbe13152team07.global.error.ErrorCode;           // TODO: 실제 패키지로 맞추기
import com.kdt.nbe13152team07.global.security.LoginUser;
import com.kdt.nbe13152team07.payment.security.ApiKeyAuthFilter;
import com.kdt.nbe13152team07.user.entity.Role;                     // TODO: 실제 패키지로 맞추기
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = CategoryController.class,
        // 결제 API용 필터. 이 테스트엔 필요 없고, PaymentProperties 빈이 없어 컨텍스트가 실패하므로 제외
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = ApiKeyAuthFilter.class
        )
)
@AutoConfigureMockMvc(addFilters = false)   // 보안 필터는 끄고, 로그인 사용자는 아래 loginAs()로 직접 넣는다
// 보안 자동 설정이 카카오 OAuth2 설정을 검사하므로 테스트용 가짜 값을 넣는다 (.env 없어도 동작)
@TestPropertySource(properties = {
        "spring.security.oauth2.client.registration.kakao.client-id=test-client-id",
        "spring.security.oauth2.client.registration.kakao.client-secret=test-client-secret"
})
class CategoryCRUDTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CategoryService categoryService;

    // ===== 테스트용 헬퍼 =====

    /**
     * @AuthenticationPrincipal LoginUser 자리에 들어갈 로그인 사용자를 직접 올린다.
     * addFilters = false라서 세션에서 SecurityContextHolder로 옮겨주는 시큐리티 필터가 꺼져 있다.
     * 그래서 필터가 하던 일을 테스트가 대신한다. MockMvc는 테스트와 같은 스레드에서 실행되므로
     * 여기서 넣은 값을 컨트롤러가 그대로 꺼내 쓴다.
     */
    private void loginAs(Role role) {
        LoginUser principal = new LoginUser(1L, role);   // TODO: LoginUser 필드 순서에 맞추기
        var auth = new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
    }

    /** 다음 테스트에 로그인 상태가 남지 않게 비운다. @Nested 안의 테스트에도 적용된다. */
    @AfterEach
    void clearLogin() {
        SecurityContextHolder.clearContext();
    }

    private CategoryResponse food() {
        return new CategoryResponse(1L, "FOOD", "식비", false);
    }

    private CategoryResponse transport() {
        return new CategoryResponse(2L, "TRANSPORT", "교통", true);
    }

    private String body(String code, String name, Boolean excludable) {
        return """
                {"code": "%s", "name": "%s", "excludable": %s}
                """.formatted(code, name, excludable);
    }

    // ===== E6 전체 조회 =====

    @Nested
    @DisplayName("GET /api/categories")
    class FindAll {

        @Test
        @DisplayName("카테고리 목록을 리스트로 돌려준다")
        void success() throws Exception {
            // given: 서비스가 이런 값을 돌려준다고 가정
            given(categoryService.findAll())
                    .willReturn(new CategoryListResponse(List.of(food(), transport())));

            // when & then: 요청을 보내고 응답을 확인
            mockMvc.perform(get("/api/categories"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2))
                    .andExpect(jsonPath("$[0].categoryId").value(1))
                    .andExpect(jsonPath("$[0].code").value("FOOD"))
                    .andExpect(jsonPath("$[0].name").value("식비"))
                    .andExpect(jsonPath("$[0].excludable").value(false))
                    .andExpect(jsonPath("$[1].categoryId").value(2));
        }

        @Test
        @DisplayName("카테고리가 없으면 빈 리스트")
        void empty() throws Exception {
            given(categoryService.findAll()).willReturn(new CategoryListResponse(List.of()));

            mockMvc.perform(get("/api/categories"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(0));
        }
    }

    // ===== id로 조회 =====

    @Nested
    @DisplayName("GET /api/categories/{categoryId}")
    class FindOne {

        @Test
        @DisplayName("존재하면 200")
        void success() throws Exception {
            given(categoryService.findOne(1L)).willReturn(food());

            mockMvc.perform(get("/api/categories/1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.categoryId").value(1))
                    .andExpect(jsonPath("$.name").value("식비"));
        }

        @Test
        @DisplayName("없으면 404")
        void notFound() throws Exception {
            given(categoryService.findOne(99L))
                    .willThrow(new BusinessException(ErrorCode.CATEGORY_NOT_FOUND));

            mockMvc.perform(get("/api/categories/99"))
                    .andExpect(status().isNotFound());
        }
    }

    // ===== 추가 =====

    @Nested
    @DisplayName("POST /api/categories")
    class Create {

        @Test
        @DisplayName("관리자가 추가하면 201 + Location 헤더")
        void success() throws Exception {
            loginAs(Role.ADMIN);   // 필터 대신 로그인 사용자를 직접 올림
            given(categoryService.create(eq(Role.ADMIN), any(CategoryCURequest.class)))
                    .willReturn(transport());

            mockMvc.perform(post("/api/categories")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body("TRANSPORT", "교통", true)))
                    .andExpect(status().isCreated())
                    .andExpect(header().string("Location", "/api/categories/2"))
                    .andExpect(jsonPath("$.categoryId").value(2))
                    .andExpect(jsonPath("$.code").value("TRANSPORT"));

            // 컨트롤러가 로그인 사용자의 role을 서비스에 제대로 넘겼는지
            then(categoryService).should().create(eq(Role.ADMIN), any(CategoryCURequest.class));
        }

        @Test
        @DisplayName("관리자가 아니면 403")
        void forbidden() throws Exception {
            loginAs(Role.USER);   // 필터 대신 로그인 사용자를 직접 올림
            given(categoryService.create(eq(Role.USER), any(CategoryCURequest.class)))   // TODO: 일반 사용자 Role 이름 맞추기
                    .willThrow(new BusinessException(ErrorCode.FORBIDDEN));

            mockMvc.perform(post("/api/categories")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body("TRANSPORT", "교통", true)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("code에 영문이 아닌 값이 들어오면 400, 서비스는 호출되지 않는다")
        void invalidCode() throws Exception {
            loginAs(Role.ADMIN);   // 필터 대신 로그인 사용자를 직접 올림
            mockMvc.perform(post("/api/categories")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body("교통", "교통", true)))
                    .andExpect(status().isBadRequest());

            then(categoryService).should(never()).create(any(), any());
        }

        @Test
        @DisplayName("code가 공백뿐이면 400 (trim 후 @NotBlank)")
        void blankCode() throws Exception {
            loginAs(Role.ADMIN);   // 필터 대신 로그인 사용자를 직접 올림
            mockMvc.perform(post("/api/categories")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body("   ", "교통", true)))
                    .andExpect(status().isBadRequest());

            then(categoryService).should(never()).create(any(), any());
        }

        @Test
        @DisplayName("excludable이 없으면 400")
        void missingExcludable() throws Exception {
            loginAs(Role.ADMIN);   // 필터 대신 로그인 사용자를 직접 올림
            mockMvc.perform(post("/api/categories")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"code": "TRANSPORT", "name": "교통"}
                                    """))
                    .andExpect(status().isBadRequest());

            then(categoryService).should(never()).create(any(), any());
        }
    }

    // ===== 수정 =====

    @Nested
    @DisplayName("PUT /api/categories/{categoryId}")
    class Update {

        @Test
        @DisplayName("관리자가 수정하면 200")
        void success() throws Exception {
            loginAs(Role.ADMIN);   // 필터 대신 로그인 사용자를 직접 올림
            CategoryResponse updated = new CategoryResponse(2L, "TRAFFIC", "교통비", true);
            given(categoryService.update(eq(Role.ADMIN), eq(2L), any(CategoryCURequest.class)))
                    .willReturn(updated);

            mockMvc.perform(put("/api/categories/2")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body("TRAFFIC", "교통비", true)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("TRAFFIC"))
                    .andExpect(jsonPath("$.name").value("교통비"));
        }

        @Test
        @DisplayName("없는 카테고리면 404")
        void notFound() throws Exception {
            loginAs(Role.ADMIN);   // 필터 대신 로그인 사용자를 직접 올림
            given(categoryService.update(eq(Role.ADMIN), eq(99L), any(CategoryCURequest.class)))
                    .willThrow(new BusinessException(ErrorCode.CATEGORY_NOT_FOUND));

            mockMvc.perform(put("/api/categories/99")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body("TRAFFIC", "교통비", true)))
                    .andExpect(status().isNotFound());
        }
    }

    // ===== 삭제 =====

    @Nested
    @DisplayName("DELETE /api/categories/{categoryId}")
    class Delete {

        @Test
        @DisplayName("관리자가 삭제하면 204")
        void success() throws Exception {
            loginAs(Role.ADMIN);   // 필터 대신 로그인 사용자를 직접 올림
            mockMvc.perform(delete("/api/categories/2"))
                    .andExpect(status().isNoContent());

            then(categoryService).should().delete(Role.ADMIN, 2L);
        }

        @Test
        @DisplayName("방 제외 카테고리나 지출에서 사용 중이면 409")
        void inUse() throws Exception {
            loginAs(Role.ADMIN);   // 필터 대신 로그인 사용자를 직접 올림
            willThrow(new BusinessException(ErrorCode.CategoryInUseException))
                    .given(categoryService).delete(Role.ADMIN, 2L);

            mockMvc.perform(delete("/api/categories/2"))
                    .andExpect(status().isConflict());   // TODO: ErrorCode에 정의된 상태 코드에 맞추기
        }

        @Test
        @DisplayName("관리자가 아니면 403")
        void forbidden() throws Exception {
            loginAs(Role.USER);   // 필터 대신 로그인 사용자를 직접 올림
            willThrow(new BusinessException(ErrorCode.FORBIDDEN))
                    .given(categoryService).delete(eq(Role.USER), anyLong());

            mockMvc.perform(delete("/api/categories/2"))
                    .andExpect(status().isForbidden());
        }
    }

    // ===== code로 검색 =====

    @Nested
    @DisplayName("GET /api/categories/code")
    class FindByCode {

        @Test
        @DisplayName("code를 포함하는 카테고리 목록")
        void success() throws Exception {
            given(categoryService.findByCode("TRANS")).willReturn(List.of(transport()));

            mockMvc.perform(get("/api/categories/code").param("code", "TRANS"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].code").value("TRANSPORT"));
        }

        @Test
        @DisplayName("code 파라미터가 없으면 400")
        void missingParam() throws Exception {
            mockMvc.perform(get("/api/categories/code"))
                    .andExpect(status().isBadRequest());

            then(categoryService).should(never()).findByCode(any());
        }
    }
}
