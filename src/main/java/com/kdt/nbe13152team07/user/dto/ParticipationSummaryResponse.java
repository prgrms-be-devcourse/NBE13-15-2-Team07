package com.kdt.nbe13152team07.user.dto;

import com.kdt.nbe13152team07.Participation.ParticipationStatus;
import com.kdt.nbe13152team07.room.PeriodType;

import java.time.LocalDate;

// 내 방 참여 목록의 한 줄 (참여 + 방 + 정산 결과)
// JPQL select new로 바로 생성 -> 엔티티를 하나씩 불러오지 않아 N+1 없음
public record ParticipationSummaryResponse(
        Long participationId,
        Long roomId,
        String roomTitle,
        PeriodType periodType,
        int budgetLimit,
        LocalDate startDate,
        LocalDate endDate,
        ParticipationStatus status,
        Boolean ranked,                 // 순위 대상 여부 (결과 없음 -> null)
        Integer rank,                   // 순위 (결과 없음, 순위 제외 -> null)
        Integer savedAmount             // 절약 금액, 음수 가능 (결과 없음 -> null)
) {

    // JPQL이 호출하는 생성자 (ranked는 저장된 값이 아니라 계산 값이라 받지 않음)
    // ranked : 결과 없음 -> null / 결과 있음 -> rank가 있으면 true, 없으면 false (순위 제외)
    // 결과 유무는 savedAmount로 판단 (DB에서 NOT NULL이라 null이면 결과 행이 없다는 뜻)
    public ParticipationSummaryResponse(
            Long participationId, Long roomId, String roomTitle, PeriodType periodType,
            int budgetLimit, LocalDate startDate, LocalDate endDate, ParticipationStatus status,
            Integer rank, Integer savedAmount
    ) {

        this(participationId, roomId, roomTitle, periodType, budgetLimit, startDate, endDate, status,
                savedAmount == null ? null : rank != null, rank, savedAmount
        );

    }

}
