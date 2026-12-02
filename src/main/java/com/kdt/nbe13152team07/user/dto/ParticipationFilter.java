package com.kdt.nbe13152team07.user.dto;

import com.kdt.nbe13152team07.Participation.ParticipationStatus;

import java.util.List;

// 내 방 참여 목록의 status 파라미터 (화면 탭 : 진행 중 / 종료)
public enum ParticipationFilter {

    // 진행 중
    ONGOING(List.of(ParticipationStatus.ACTIVE)),
    // 종료 : 포기 + 완료 (ROOM_CANCELED는 명세대로 제외)
    FINISHED(List.of(ParticipationStatus.GIVEN_UP, ParticipationStatus.COMPLETED));

    private final List<ParticipationStatus> statuses;   // 이 탭에 포함할 참여 상태들

    ParticipationFilter(List<ParticipationStatus> statuses) {
        this.statuses = statuses;
    }
    
    public List<ParticipationStatus> getStatuses() {
        return statuses;
    }

}
