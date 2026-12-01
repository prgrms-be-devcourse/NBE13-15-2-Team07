package com.kdt.nbe13152team07.ChallengeResult;

import com.kdt.nbe13152team07.ChallengeResult.ExcludedReason;


public record ResultResponse(
    Long roomId,
    int budgetLimit,
    int usedAmount,
    int savedAmount,
    boolean ranked,
    Integer rank,
    int rankedCount,
    ExcludedReason excludedReason,
    Group group
) {
    public record Group(Integer maxUsed, Integer minUsed, Integer averageUsed, Integer medianUsed) {

    }
}

