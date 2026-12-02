package com.kdt.nbe13152team07.global.security.oauth;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;

import java.util.Map;

// 카카오 사용자 정보 응답에서 우리가 쓰는 값만 꺼냄 (id, 닉네임, 프로필 이미지)
// 응답 모양 : {"id": 123, "kakao_account": {"profile": {"nickname": "...", "profile_image_url": "..."}}}
public record KakaoUserInfo(
        String kakaoId,             // 카카오 회원번호
        String nickname,            // 카카오 닉네임 (동의 안 했거나 없으면 null)
        String profileImageUrl      // 프로필 이미지 주소 (없으면 null)
) {

    // 카카오 응답(Map) -> KakaoUserInfo로 변환
    public static KakaoUserInfo from(Map<String, Object> attributes) {

        // id는 회원을 구분하는 유일한 값이라 필수 -> 없으면 바로 로그인 실패 (실패 핸들러로 이동)
        Object id = attributes.get("id");

        if (id == null || id.toString().isBlank()) {
            throw new OAuth2AuthenticationException(new OAuth2Error("Invalid_user_info"), "카카오 사용자 id가 없습니다.");
        }

        // kakao_account -> profile 두 단계 (동의 안 하면 중간이 없을 수 있음)
        Map<?, ?> profile = getMap(getMap(attributes, "kakao_account"), "profile");

        return new KakaoUserInfo(
                id.toString(),
                getString(profile, "nickname"),
                getString(profile, "profile_image_url")
        );

    }

    // 값이 Map일 때만 반환, 아니면 null (source가 null이어도 null -> 중첩 호출해도 NPE 없음)
    private static Map<?, ?> getMap(Map<?, ?> source, String key) {

        if (source != null && source.get(key) instanceof Map<?, ?> map) {
            return map;
        }

        return null;

    }

    // 값이 비어 있지 않은 문자열일 때만 반환, 아니면 null
    private static String getString(Map<?, ?> source, String key) {

        if (source != null && source.get(key) instanceof String value && !value.isBlank()) {
            return value;
        }

        return null;

    }

}
