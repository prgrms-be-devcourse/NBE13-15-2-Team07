package com.kdt.nbe13152team07.ChallengeResult;

import java.time.OffsetDateTime;

public record MyResultSummary(
        Long participationId,
        Long roomId,
        String roomTitle,
        boolean ranked,
        Integer rank,
        int savedAmount,
        ExcludedReason excludedReason,
        OffsetDateTime settledAt
) {
    public static MyResultSummary fromChallenge(ChallengeResult r) {
        return new MyResultSummary(
                r.getParticipation().getId(),   // 참여 id
                r.getRoom().getId(),
                r.getRoom().getTitle(),
                r.isRanked(),
                r.getRankNo(),
                r.getSavedAmount(),
                r.getExcludedReason(),
                r.getSettledAt()
        );
    }
}
