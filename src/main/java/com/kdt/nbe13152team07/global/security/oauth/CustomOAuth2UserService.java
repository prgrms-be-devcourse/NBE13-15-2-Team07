package com.kdt.nbe13152team07.global.security.oauth;

import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

// 카카오 로그인 후 회원 처리 : kakao_id로 회원 찾고 없으면 가입 -> KakaoOAuth2User 반환
// 카카오 사용자 정보 조회는 부모 (DefaultOAuth2UserService)가 하고, 그 뒤 처리만 덧붙임
// @Transactional을 붙이지 않은 이유
//      -> 메서드 전체를 트랜잭션 하나로 묶으면, saveAndFlush에서 UK 위반이 나는 순간 그 트랜잭션에 롤백 전용 표시가 붙음
//      -> 재조회해도 메서드 종료 시 UnexpectedRollbackException이 남
//      -> 묶지 않으면 조회와 저장이 각자 짧은 트랜잭션이라 실패한 저장만 롤백됨
@Service
@RequiredArgsConstructor
public class CustomOAuth2UserService extends DefaultOAuth2UserService {

    // 닉네임 규칙
    private static final int NICKNAME_MIN_LENGTH = 2;               // 닉네임 최소 길이
    private static final int NICKNAME_MAX_LENGTH = 10;              // 닉네임 최대 길이
    private static final int PREFIX_LENGTH = 6;                     // 접두어 6자
    private static final String DEFAULT_NICKNAME = "짠돌이";         // 기본값
    private static final int MAX_ATTEMPTS = 5;                      // 최대 5번 시도

    private final UserRepository userRepository;
    private final Clock clock;                                      // 가입 시각 (LocalDateTime.now() 직접 호출 금지)

    // 카카오 로그인 콜백에서 Spring이 호출
    @Override
    public OAuth2User loadUser(OAuth2UserRequest userRequest) throws OAuth2AuthenticationException {

        // 부모가 카카오 /v2/user/me 호출해서 사용자 정보를 가져옴
        OAuth2User oAuth2User = super.loadUser(userRequest);
        // 필요한 값만 꺼냄
        KakaoUserInfo info = KakaoUserInfo.from(oAuth2User.getAttributes());

        // 있으면 로그인, 없으면 가입 (탈퇴 회원은 kakao_id가 null이라 안 찾아져서 새 회원으로 가입)
        User user = userRepository.findByKakaoId(info.kakaoId())
                .orElseGet(() -> signUp(info));

        // principal로 저장될 객체 (성공 핸들러가 userId, role을 꺼냄)
        return new KakaoOAuth2User(oAuth2User.getAttributes(), user.getId(), user.getRole());

    }

    // 가입 : 닉네임 정하기 -> 저장 (동시 가입 처리 포함)
    private User signUp(KakaoUserInfo info) {

        // 카카오 닉네임 규칙에 맞게 다듬어서 저장
        String base = baseNickname(info.nickname());

        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {

            // 첫 시도는 원래 닉네임으로 진행, 이후는 숫자를 붙임
            String nickname = (attempt == 0) ? base : withRandomSuffix(base);

            // 닉네임이 있으면 저장하지 않고 다음 후보로 넘어감
            if (userRepository.existsByNickname(nickname)) {
                continue;
            }

            // 저장하고 바로 DB에 보냄, flush가 있어야 UK 위반을 이 자리에서 판단할 수 있음
            try {
                User user = User.create(info.kakaoId(), nickname, info.profileImageUrl(), LocalDateTime.now(clock));
                return userRepository.saveAndFlush(user);
            } catch (DataIntegrityViolationException e) {
                // UK 위반 원인 두 가지
                //   kakao_id : 같은 카카오 계정 동시 첫 로그인 -> 다시 조회하면 먼저 가입된 회원이 있음 -> 그 회원으로 로그인
                //   nickname : 다른 사람이 같은 닉네임으로 동시 가입 -> 조회해도 없음 -> 다음 후보로 재시도
                Optional<User> existing = userRepository.findByKakaoId(info.kakaoId());
                if (existing.isPresent()) {
                    return existing.get();
                }
            }

        }

        // 5번 모두 실패 시 실패 핸들러로 이동
        throw new OAuth2AuthenticationException(new OAuth2Error("nickname_unavailable"), "가입 닉네임을 정하지 못했습니다.");

    }

    // 카카오 닉네임 다듬기 : 공백 제거 -> 10자로 자르기 -> 2자 미만이거나 없으면 기본값
    private String baseNickname(String kakaoNickname) {

        if (kakaoNickname == null) {
            return DEFAULT_NICKNAME;
        }

        String cut = cutCodePoints(kakaoNickname.strip(), NICKNAME_MAX_LENGTH);

        if (cut.codePointCount(0, cut.length()) < NICKNAME_MIN_LENGTH) {
            return DEFAULT_NICKNAME;
        }

        return cut;

    }

    // 중복일 때 후보 : 앞 6자 + 숫자 4자리
    // ThreadLocalRandom : 여러 요청이 동시에 써도 서로 기다리지 않는 난수 (보안용 아님)
    private String withRandomSuffix(String base) {
        String prefix = cutCodePoints(base, PREFIX_LENGTH);
        int number = ThreadLocalRandom.current().nextInt(10000);
        return prefix + String.format("%04d", number);
    }

    // 글자(code point) 단위로 자르기 (substring은 이모지가 반으로 쪼개질 수 있음)
    private String cutCodePoints(String value, int max) {
        return value.codePoints()
                .limit(max)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
    }


}
