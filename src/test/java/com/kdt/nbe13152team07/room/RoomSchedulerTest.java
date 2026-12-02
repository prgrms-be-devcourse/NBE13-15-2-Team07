package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.ChallengeResult.ResultService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/*
 * RoomScheduler.startRoomsAtMidnight() 단위 테스트 (Mockito)
 * 확인하는 것: 방마다 따로 처리해서, 한 방이 실패해도 나머지 방은 처리되는지
 * (재영님의 closeRooms·settleRooms는 이 테스트의 범위가 아님)
 */
@ExtendWith(MockitoExtension.class)
class RoomSchedulerTest {

    // 오늘을 2026-11-24(서울)로 고정
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 24);
    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-11-24T03:00:00Z"), ZoneId.of("Asia/Seoul"));

    @Mock RoomService roomService;
    @Mock ResultService resultService;
    @Mock RoomRepository roomRepository;

    private RoomScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new RoomScheduler(roomService, resultService, roomRepository, fixedClock);
    }

    @Test
    void 한_방이_실패해도_나머지_방은_처리한다() {
        given(roomService.findRoomIdsToStart(TODAY)).willReturn(List.of(1L, 2L, 3L));
        // 2번 방 처리 중 예외 (예: 예상 못 한 데이터, DB 오류)
        willThrow(new RuntimeException("2번 방 실패")).given(roomService).startRoom(2L, TODAY);

        // 스케줄러 자체는 예외를 밖으로 던지지 않는다
        assertDoesNotThrow(() -> scheduler.startRoomsAtMidnight());

        verify(roomService).startRoom(1L, TODAY);
        verify(roomService).startRoom(2L, TODAY);
        verify(roomService).startRoom(3L, TODAY);   // ← 2번이 실패해도 3번까지 간다 (이번 수정의 핵심)
    }

    @Test
    void 시작할_방이_없으면_아무것도_처리하지_않는다() {
        given(roomService.findRoomIdsToStart(TODAY)).willReturn(List.of());

        scheduler.startRoomsAtMidnight();

        verify(roomService, never()).startRoom(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}