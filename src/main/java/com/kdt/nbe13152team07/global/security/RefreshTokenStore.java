package com.kdt.nbe13152team07.global.security;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

// refresh 토큰 저장소 : Redis에 refresh 토큰을 저장·비교·삭제
// 키 -> refresh:{userId}, 값 -> 토큰의 SHA-256 해시, TTL -> refresh 유효기간 14일
// 원본 대신 해시를 저장 -> Redis가 유출되어도 원본 토큰을 바로 쓸 수 없음
// 회원당 1개만 저장 -> 새로 로그인하면 덮어써서 이전 refresh는 무효
@Component
@RequiredArgsConstructor
public class RefreshTokenStore {

    // Redis 키 접두어 (형식 -> refresh:1)
    private static final String KEY_PREFIX = "refresh:";

    // 문자열 키·값 전용 Redis 도구
    private final StringRedisTemplate redisTemplate;
    // refresh 유효기간을 TTL로 사용 -> 토큰 만료와 Redis 만료를 같게 맞춤
    private final JwtProvider jwtProvider;

    // refresh 토큰 저장 메서드 : 해시로 변경 후 TTL과 함께 저장 (이미 있으면 덮어쓰고 TTL 다시 시작)
    public void save(Long userId, String refreshToken) {

        // set(키, 값, TTL) : 저장과 만료 설정을 한 번에 진행
        redisTemplate.opsForValue().set(
                key(userId),                                // 키
                hash(refreshToken),                         // refresh 토큰 값 -> 해시로 변경 후 저장
                jwtProvider.getRefreshTokenValidity()       // TTL
        );

    }

    // refresh 토큰 비교 : 요청 토큰의 해시가 저장된 해시와 같으면 true
    // 예외 없이 true/false만 반환 -> false일 때 401은 AuthService가 처리
    public boolean matches(Long userId, String refreshToken) {

        // 저장된 해시 조회 (키 없으면 null)
        String stored = redisTemplate.opsForValue().get(key(userId));

        // 값 없음 -> 경우의 수 3가지 (1. TTL 만료, 2. 로그아웃, 3. 탈퇴) -> 재발급 불가
        if(stored == null) {
            return false;
        }

        // 두 바이트 배열이 같은지 비교 -> 같으면 true
        // 왜 String.equals를 쓰면 안 되는가?
        //      -> equals는 다른 글자를 만나는 순간 멈춤. 앞 부분이 많이 맞을수록 응답이 아주 조금 늦어지는데, 공격자가 이 시간 차이를 재서 값을 한 글자씩 추측할 수 있음
        //      -> isEqual은 항상 끝까지 비교해서 위 상황이 벌어지지 않음
        return MessageDigest.isEqual(
                stored.getBytes(StandardCharsets.UTF_8),                // Redis에 저장된 해시를 바이트로
                hash(refreshToken).getBytes(StandardCharsets.UTF_8)     // 요청 토큰을 위와 같은 방식으로 해시해서 바이트로
        );

    }

    // refresh 토큰 삭제 : 로그아웃·탈퇴 시 호출 -> 이후 그 토큰으로 재발급 불가
    public void delete(Long userId) {
        redisTemplate.delete(key(userId));
    }

    // Redis 키 만들기 (refresh:{userId}) -> save·matches·delete가 같은 키를 쓰도록 한 곳에서 생성
    private String key(Long userId) {

        return KEY_PREFIX + userId;

    }

    // 토큰을 SHA-256 해시로 바꿔 hex 문자열(64자)로 반환
    // 같은 토큰은 항상 같은 해시
    private String hash(String token) {

        try {

            // SHA-256 계산기 생성
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            // 토큰 문자열 -> UTF-8 바이트 -> 해시 계산 (결과는 항상 32바이트)
            byte[] hashed = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            // 32바이트 -> 16진수 문자열 64자로 변환
            return HexFormat.of().formatHex(hashed);

        } catch (NoSuchAlgorithmException e) {

            // SHA-256은 모든 JVM에 기본 포함이라 실제로는 발생하지 않음
            // checked 예외(NoSuchAlgorithmException)라서 throws를 다는 걸 피하려고 unchecked(IllegalStateException)로 변환
            // e를 원인으로 넘겨서 로그에 원래 예외까지 같이 남김
            throw new IllegalStateException("SHA-256 알고리즘을 사용할 수 없습니다.", e);

        }

    }

}
