package com.kdt.nbe13152team07.user.dto;

import com.kdt.nbe13152team07.user.entity.Tier;

public record TierResponse(
        int score,
        Tier Tier
) {
}
