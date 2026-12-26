package com.kdt.nbe13152team07.room;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class RoomStartupRecovery {
    private final RoomScheduler scheduler;

    @EventListener(ApplicationReadyEvent.class)
    public void recover(){
        run("시작",scheduler::startRoomsAtMidnight);
        run("마감",scheduler::closeRooms);
        run("정산",scheduler::settleRooms);
    }
    private void run(String name,Runnable task){
        try{
            task.run();
        } catch(Exception e){
            log.error("재시작 후 {} 처리 실패",name,e);
        }
    }

}
