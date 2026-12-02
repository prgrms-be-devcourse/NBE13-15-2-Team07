package com.kdt.nbe13152team07.Participation;

import java.time.LocalDate;

public record DashBoardResponse(
        Long roomId,
        int budgetLimit,
        int usedAmount,
        int excludedAmount,
        int remaining,
        LocalDate startDate,
        LocalDate endDate,
        Long remainingDays,
        Long dailyRecommended
) {
}
