package com.kdt.nbe13152team07.Expense;

import java.time.OffsetDateTime;

public record ExpenseResponse(
        Long expenseId,
        int amount,
        String categoryName,
        String merchantName,
        OffsetDateTime spentAt,
        boolean excluded
) {
}