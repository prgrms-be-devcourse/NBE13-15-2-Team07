package com.kdt.nbe13152team07.user.dto;

public record TokenResponse(
        String accessToken,
        long expiresIn
) {

    public static TokenResponse from(IssuedTokens tokens) {
        return new TokenResponse(tokens.accessToken(), tokens.expiresIn());
    }

}
