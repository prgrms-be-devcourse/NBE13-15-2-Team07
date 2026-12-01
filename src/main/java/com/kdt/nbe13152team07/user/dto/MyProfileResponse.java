package com.kdt.nbe13152team07.user.dto;

import com.kdt.nbe13152team07.Participation.ParticipationStatus;
import com.kdt.nbe13152team07.room.RoomStatus;
import com.kdt.nbe13152team07.user.entity.Role;

// 내 정보 조회, 닉네임 수정 공통 응답
public record MyProfileResponse(
        Long userId,
        String nickname,
        String profileImageUrl,
        Role role,
        boolean paymentLinked,                          // 통장 연결 여부
        CurrentParticipation currentParticipation       // 진행 중인 참여 정보, 없으면 null이라서 객체 타입
) {

    // 진행 중인 참여 1건
    // 이 응답에서만 쓰기 때문에 중첩 record로 구현
    public record CurrentParticipation(
        Long participationId,
        Long roomId,
        String roomTitle,
        ParticipationStatus participationStatus,
        RoomStatus roomStatus
    ) {
    }

}
