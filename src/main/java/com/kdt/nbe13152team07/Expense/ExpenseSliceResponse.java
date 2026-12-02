package com.kdt.nbe13152team07.Expense;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.kdt.nbe13152team07.Participation.ExpenseSummary;
import com.kdt.nbe13152team07.global.common.SliceResponse;
import org.springframework.data.domain.Slice;

public record ExpenseSliceResponse(
        long totalUsed,
        long totalExcluded,
        @JsonUnwrapped SliceResponse<ExpenseResponse> slice
        ) {
    public static ExpenseSliceResponse ofExpense(ExpenseSummary summary, Slice<ExpenseResponse>slice){
        return new ExpenseSliceResponse(
                summary.usedAmount(),
                summary.excludedAmount(),
                SliceResponse.from(slice)
        );
    }
}
