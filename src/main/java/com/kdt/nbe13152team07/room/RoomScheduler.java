package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.ChallengeResult.ResultService;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

// 매일 서울 기준 00:00에 시작일이 된 방을 처리한다 (명세 v4.1 "방 시작·자동 삭제 스케줄러")
@Component
public class RoomScheduler {

    private final RoomService roomService;
    private final ResultService resultService;
    private final RoomRepository roomRepository;
    private final Clock clock;

    public RoomScheduler(RoomService roomService, ResultService resultService,RoomRepository roomRepository,Clock clock) {
        this.roomService = roomService;
        this.resultService=resultService;
        this.roomRepository=roomRepository;
        this.clock = clock;
    }

    @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Seoul")
    public void startRoomsAtMidnight() {
        roomService.startRooms(LocalDate.now(clock));
    }
    @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Seoul")   // 00:00
    public void closeRooms() {
        // endDate가 된 IN_PROGRESS 방 → SETTLING
        resultService.closeRoom();
    }
    // 00:01 SETTLING인 방 정산 → SETTLED
    @Scheduled(cron = "0 1 0 * * *", zone = "Asia/Seoul")
    public void settleRooms() {
        List<Long> roomIds = roomRepository.findIdsByStatus(RoomStatus.SETTLING);
        for (Long roomId : roomIds) {
                resultService.settleRoom(roomId);
        }
    }
}