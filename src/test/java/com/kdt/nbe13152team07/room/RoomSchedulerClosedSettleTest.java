package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.ChallengeResult.ResultService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willDoNothing;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

/**
 * RoomScheduler 단위 테스트.
 */
@ExtendWith(MockitoExtension.class)
class RoomSchedulerClosedSettleTest {

    @Mock
    private RoomService roomService;

    @Mock
    private ResultService resultService;

    @Mock
    private RoomRepository roomRepository;

    private RoomScheduler scheduler;

    @BeforeEach
    void setUp() {
        // 2026-12-02 00:01 KST로 시계를 고정
        Clock fixedClock = Clock.fixed(
                Instant.parse("2026-12-01T15:01:00Z"), ZoneId.of("Asia/Seoul"));
        scheduler = new RoomScheduler(roomService, resultService, roomRepository, fixedClock);
    }

    // =====================================================================
    // 00:00 closeRooms
    // =====================================================================

    @Nested
    @DisplayName("closeRooms (00:00, 종료일이 된 방 → SETTLING)")
    class CloseRooms {

        @Test
        @DisplayName("ResultService.closeRoom()을 한 번 부른다")
        void delegatesToService() {
            scheduler.closeRooms();

            then(resultService).should(times(1)).closeRoom();
        }

        @Test
        @DisplayName("정산(settleRoom)은 부르지 않는다. 마감과 정산은 다른 시각에 따로 실행된다")
        void doesNotSettle() {
            scheduler.closeRooms();

            then(resultService).should(never()).settleRoom(anyLong());
        }
    }

    // =====================================================================
    // 00:01 settleRooms
    // =====================================================================

    @Nested
    @DisplayName("settleRooms (00:01, SETTLING인 방 → 정산 → SETTLED)")
    class SettleRooms {

        @Test
        @DisplayName("SETTLING 상태인 방만 조회한다")
        void queriesSettlingRooms() {
            given(roomRepository.findIdsByStatus(RoomStatus.SETTLING)).willReturn(List.of());

            scheduler.settleRooms();

            then(roomRepository).should().findIdsByStatus(RoomStatus.SETTLING);
        }

        @Test
        @DisplayName("조회된 방마다 settleRoom을 한 번씩, 순서대로 부른다")
        void settlesEachRoom() {
            given(roomRepository.findIdsByStatus(RoomStatus.SETTLING)).willReturn(List.of(1L, 2L, 3L));

            scheduler.settleRooms();

            InOrder order = inOrder(resultService);
            order.verify(resultService).settleRoom(1L);
            order.verify(resultService).settleRoom(2L);
            order.verify(resultService).settleRoom(3L);
            then(resultService).should(times(3)).settleRoom(anyLong());
        }

        @Test
        @DisplayName("정산할 방이 없으면 settleRoom을 부르지 않는다")
        void noRooms() {
            given(roomRepository.findIdsByStatus(RoomStatus.SETTLING)).willReturn(List.of());

            scheduler.settleRooms();

            then(resultService).should(never()).settleRoom(anyLong());
        }

        @Test
        @DisplayName("한 방의 정산이 실패해도 나머지 방은 계속 정산하고, 예외를 밖으로 던지지 않는다")
        void oneFailureDoesNotStopOthers() {
            given(roomRepository.findIdsByStatus(RoomStatus.SETTLING)).willReturn(List.of(1L, 2L, 3L));
            willDoNothing().given(resultService).settleRoom(anyLong());
            willThrow(new RuntimeException("DB 오류")).given(resultService).settleRoom(2L);

            scheduler.settleRooms();

            then(resultService).should().settleRoom(1L);
            then(resultService).should().settleRoom(2L);
            then(resultService).should().settleRoom(3L);
        }
    }
}