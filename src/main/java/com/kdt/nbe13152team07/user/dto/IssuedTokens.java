package com.kdt.nbe13152team07.user.dto;

public record IssuedTokens(
        String accessToken,
        String refreshToken,
        long expiresIn
) {
}
