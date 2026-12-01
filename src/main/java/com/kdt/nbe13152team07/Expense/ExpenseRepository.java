package com.kdt.nbe13152team07.Expense;

import com.kdt.nbe13152team07.Categories.Categories;
import com.kdt.nbe13152team07.Participation.ExpenseSummary;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.OffsetDateTime;



public interface ExpenseRepository extends JpaRepository<Expense,Long> {
    Boolean existsByPaymentTxId(String Id);
    Boolean existsByCategoryId(Categories categories);
    //목록
    @Query("""
    select new com.kdt.nbe13152team07.Expense.ExpenseResponse(
    e.id,e.amount,c.name,e.merchantName,e.spentAt,
    case when c.id member of r.excludedCategoryIds then true else false end
    )
    from Expense e
    join e.categoryId c
    join e.participationId p
    join p.room r
    where p.user.id = :userId
    and e.spentAt >= :start and e.spentAt < :end
    and (:categoryId is null or c.id = :categoryId)
    and e.canceledAt is null
    order by e.spentAt desc,e.id desc
""")
    Slice<ExpenseResponse>findMyExpenseItems(@Param("userId") Long userId,
    @Param("start") OffsetDateTime start,
    @Param("end") OffsetDateTime end,
    @Param("categoryId") Long categoryId,
    Pageable pageable);

    // 합계 (조건 전체)
    @Query("""
            select new com.kdt.nbe13152team07.Participation.ExpenseSummary(
                cast(coalesce(sum(case when c.id member of r.excludedCategoryIds then 0 else e.amount end), 0L)as Integer),
                cast(coalesce(sum(case when c.id member of r.excludedCategoryIds then e.amount else 0 end), 0L)as Integer)
            )
            from Expense e
            join e.categoryId c
            join e.participationId p
            join p.room r
            where p.user.id = :userId
              and e.spentAt >= :start and e.spentAt < :end
              and (:categoryId is null or c.id = :categoryId)
              and e.canceledAt is null
            """)
    ExpenseSummary summarizeMyExpenses(@Param("userId") Long userId,
                                       @Param("start") OffsetDateTime start,
                                       @Param("end") OffsetDateTime end,
                                       @Param("categoryId") Long categoryId);

    Expense findByPaymentTxId(String TxId);
}
