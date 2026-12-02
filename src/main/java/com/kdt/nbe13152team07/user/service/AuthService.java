package com.kdt.nbe13152team07.user.service;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.global.security.JwtProvider;
import com.kdt.nbe13152team07.global.security.RefreshTokenStore;
import com.kdt.nbe13152team07.user.dto.IssuedTokens;
import com.kdt.nbe13152team07.user.entity.Role;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 인증 토큰 업무 규칙 : 발급, 재발급, 로그아웃
@Service
@RequiredArgsConstructor
public class AuthService {

    private final JwtProvider jwtProvider;                  // 토큰 생성 및 검증
    private final RefreshTokenStore refreshTokenStore;      // refresh 해시를 저장, 비교, 삭제
    private final UserRepository userRepository;            // 재발급 때 회원 상태와 role을 확인

    // 토큰 한 쌍 발급 -> access(30분, role 포함) + refresh(14일) -> refresh 해시를 Redis에 저장
    // 회원 확인은 호출하는 쪽에서 끝낸 상태로 호출
    public IssuedTokens issueTokens(Long userId, Role role) {

        String accessToken = jwtProvider.createAccessToken(userId, role);       // access 토큰 생성
        String refreshToken = jwtProvider.createRefreshToken(userId);           // refresh 토큰 생성

        // Redis에 refresh 토큰을 해시로 변환해 저장 -> 저장 실패 시 토큰이 나가지 않음
        refreshTokenStore.save(userId, refreshToken);

        // access 토큰은 응답 본문, refresh는 쿠키로 나갈 수 있게 다 묶어서 반환
        return new IssuedTokens(
                accessToken,
                refreshToken,
                jwtProvider.getAccessTokenValidity().toSeconds()    // 1800초
        );

    }

    // 토큰 재발급 : 쿠키의 refresh를 검증하고 <새 access 토큰 + 새 refresh 토큰>을 발급
    @Transactional(readOnly = true)
    public IssuedTokens reissue(String refreshToken) {

        // 쿠키에 refresh 토큰이 없거나 빈 값이라면 401 에러
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        // 서명, 만료, tokenType(=refresh) 검사 후 userId 추출
        Long userId = jwtProvider.parseRefreshToken(refreshToken);

        // Redis 장부와 대조
        if (!refreshTokenStore.matches(userId, refreshToken)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        // 활성 회원 확인 + 새 access에 넣을 최신 role 조회
        User user = userRepository.findById(userId)
                .filter(found -> !found.isWithdrawn())
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));

        // 새 토큰 한 쌍 발급 + Redis 덮어쓰기 -> 방금 사용한 refresh는 무효
        return issueTokens(user.getId(), user.getRole());

    }

    // 로그아웃 : Redis의 refresh 토큰 삭제
    // 키가 없어도 오류 없이 끝남
    // 이미 발급된 access 토큰은 만료 시각 즉 최대 30분까지 유효 -> 서버에 저장하지 않는 토큰이라 즉시 무효화 불가
    public void logout(Long userId) {
        refreshTokenStore.delete(userId);
    }

}
