package com.kdt.nbe13152team07.global.security.oauth;

import com.kdt.nbe13152team07.user.entity.Role;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.OAuth2User;

import java.util.Collection;
import java.util.List;
import java.util.Map;

// 카카오 로그인 성공 후 principal로 저장되는 사용자 객체
// 기본 구현 (DefaultOAuth2User)과 달리 회원의 userId, role을 담음 -> 성공 핸들러가 꺼내서 JWT 발급
@Getter
public class KakaoOAuth2User implements OAuth2User {

    private final Map<String, Object> attributes;   // 카카오 원본 응답 (OAuth2User 인터페이스가 요구)
    private final Long userId;                      // 우리 서비스 회원 id
    private final Role role;                        // USER / ADMIN

    public KakaoOAuth2User(Map<String, Object> attributes, Long userId, Role role) {
        this.attributes = attributes;
        this.userId = userId;
        this.role = role;
    }

    // 권한 : ROLE_USER 형식 (JWT 필터와 같은 규칙)
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    // 기본 구현은 카카오 id를 반환, 그걸 우리 userId로 착각하면 엉뚱한 회원에게 토큰이 발급되기에 우리 userId로 변경
    @Override
    public String getName() {
        return String.valueOf(userId);
    }

}
