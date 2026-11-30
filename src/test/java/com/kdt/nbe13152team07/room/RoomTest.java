package com.kdt.nbe13152team07.room;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/*
 * Room 상태 변경 메서드 단위 테스트 (순수 Java, DB·스프링 없이 실행)
 * - start(): 모집 중일 때만 진행 중으로
 * - delete(): 모집 중이거나 진행 중일 때만 DELETED로 (명세 v4.1: P2 포기 후 2명 미만, 시작일 인원 부족, R7 0명)
 */
class RoomTest {

    // 새 방은 생성자에서 항상 RECRUITING으로 시작한다
    private Room newRoom() {
        return new Room("12월 첫째 주 짠테크", PeriodType.WEEK1, Visibility.PUBLIC, 100000, 20,
                LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 9), null, Set.of());
    }

    @Test
    void 새_방은_모집_중이다() {
        assertEquals(RoomStatus.RECRUITING, newRoom().getStatus());
    }

    // ===== start() =====

    @Test
    void 모집_중인_방을_시작하면_진행_중이_된다() {
        Room room = newRoom();

        room.start();

        assertEquals(RoomStatus.IN_PROGRESS, room.getStatus());
    }

    @Test
    void 이미_진행_중인_방은_다시_시작할_수_없다() {
        Room room = newRoom();
        room.start();

        assertThrows(IllegalStateException.class, room::start);
        assertEquals(RoomStatus.IN_PROGRESS, room.getStatus(), "예외가 나면 상태는 그대로");
    }

    @Test
    void 닫힌_방은_시작할_수_없다() {
        Room room = newRoom();
        room.delete();

        assertThrows(IllegalStateException.class, room::start);
        assertEquals(RoomStatus.DELETED, room.getStatus());
    }

    // ===== delete() =====

    @Test
    void 모집_중인_방을_닫으면_DELETED가_된다() {
        // 시작일 인원 부족, R7 마지막 사람 퇴장
        Room room = newRoom();

        room.delete();

        assertEquals(RoomStatus.DELETED, room.getStatus());
    }

    @Test
    void 진행_중인_방을_닫으면_DELETED가_된다() {
        // 재영님 P2: 포기 후 남은 참여자가 2명 미만
        Room room = newRoom();
        room.start();

        room.delete();

        assertEquals(RoomStatus.DELETED, room.getStatus());
    }

    @Test
    void 이미_닫힌_방은_다시_닫을_수_없다() {
        Room room = newRoom();
        room.delete();

        assertThrows(IllegalStateException.class, room::delete);
        assertEquals(RoomStatus.DELETED, room.getStatus());
    }
}