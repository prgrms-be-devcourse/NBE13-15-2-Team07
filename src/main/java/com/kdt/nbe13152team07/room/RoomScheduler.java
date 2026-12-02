package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.ChallengeResult.ResultService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

// 매일 서울 기준 00:00에 시작일이 된 방을 처리한다 (명세 v4.1 "방 시작·자동 삭제 스케줄러")
@Component
public class RoomScheduler {

    private final RoomService roomService;
    private final ResultService resultService;
    private final RoomRepository roomRepository;
    private final Clock clock;
    private static final Logger log = LoggerFactory.getLogger(RoomScheduler.class);

    public RoomScheduler(RoomService roomService, ResultService resultService,RoomRepository roomRepository,Clock clock) {
        this.roomService = roomService;
        this.resultService=resultService;
        this.roomRepository=roomRepository;
        this.clock = clock;
    }

    @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Seoul")
    public void startRoomsAtMidnight() {
        LocalDate today = LocalDate.now(clock);
        for (Long roomId : roomService.findRoomIdsToStart(today)) {
            try {
                roomService.startRoom(roomId, today);
            } catch (Exception e) {
                // 한 방이 실패해도 다음 방은 계속 처리
                log.error("시작일 처리 실패 roomId={}", roomId, e);
            }
        }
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
           try{ resultService.settleRoom(roomId);}
           catch(Exception e){
               log.error("정산 실패 roomId={}",roomId,e);
           }
        }
    }
}