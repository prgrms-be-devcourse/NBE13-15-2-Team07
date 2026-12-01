package com.kdt.nbe13152team07.user.dto;

import com.kdt.nbe13152team07.global.validation.Nickname;
import jakarta.validation.constraints.NotNull;

// 닉네임 수정 요청 본문
public record NicknameUpdateRequest(
        // @NotNull : 누락 및 null 금지 / @Nickname : 공백 제거 후 2~10자
        @NotNull(message = "닉네임은 필수입니다.") @Nickname String nickname
) {
}
