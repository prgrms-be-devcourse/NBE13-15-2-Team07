package com.kdt.nbe13152team07.room;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;

// 매일 서울 기준 00:00에 시작일이 된 방을 처리한다 (명세 v4.1 "방 시작·자동 삭제 스케줄러")
@Component
public class RoomScheduler {

    private final RoomService roomService;
    private final Clock clock;

    public RoomScheduler(RoomService roomService, Clock clock) {
        this.roomService = roomService;
        this.clock = clock;
    }

    @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Seoul")
    public void startRoomsAtMidnight() {
        roomService.startRooms(LocalDate.now(clock));
    }
}