package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.global.redis.RedisLockManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/*
 * RoomLockFacade 단위 테스트 (Redis·DB 없이 Mockito로 실행)
 * 확인하는 것: 어떤 API가 "어떤 키를, 어떤 순서로" 잠그는지, 그리고 락이 필요 없는 경우엔 락을 안 잡는지
 * (락이 실제로 동시 요청을 막는지는 Redis가 필요한 통합 테스트의 몫)
 */
@ExtendWith(MockitoExtension.class)
class RoomLockFacadeTest {

    private static final Long USER_ID = 1L;
    private static final Long ROOM_ID = 7L;
    private static final String INVITE_CODE = "K7M2QX9A";

    @Mock RedisLockManager lockManager;
    @Mock RoomService roomService;
    @Mock RoomRepository roomRepository;

    private RoomLockFacade facade;

    @BeforeEach
    void setUp() {
        facade = new RoomLockFacade(lockManager, roomService, roomRepository);
    }

    // 가짜 lockManager는 원래 넘겨받은 작업(람다)을 실행하지 않는다.
    // 그래서 "executeWithLock이 불리면, 두 번째 인자로 받은 작업을 그대로 실행해서 그 결과를 돌려줘"라고 알려 준다.
    private void lockAlwaysSucceeds() {
        given(lockManager.executeWithLock(anyList(), any()))
                .willAnswer(invocation -> {
                    Supplier<?> action = invocation.getArgument(1);   // 두 번째 인자 = () -> roomService.xxx(...)
                    return action.get();                              // 그 작업을 실제로 실행
                });
    }

    // ===== R2 방 만들기 =====

    @Test
    void 방_만들기는_사용자_락_하나로_감싼다() {
        lockAlwaysSucceeds();
        RoomCreateRequest request = mock(RoomCreateRequest.class);

        facade.create(USER_ID, request);

        verify(lockManager).executeWithLock(eq(List.of("lock:user:1")), any());
        verify(roomService).create(USER_ID, request);
    }

    // ===== R6 방 참여 =====

    @Test
    void roomId로_참여하면_방_락_다음_사용자_락_순서로_잡는다() {
        lockAlwaysSucceeds();
        RoomJoinRequest request = new RoomJoinRequest(ROOM_ID, null);

        facade.join(USER_ID, request);

        // List.of(...)의 equals는 순서까지 비교한다 → room → user 순서가 바뀌면 실패
        verify(lockManager).executeWithLock(eq(List.of("lock:room:7", "lock:user:1")), any());
        verify(roomService).join(USER_ID, request);
        verify(roomRepository, never()).findByInviteCode(any());   // roomId를 이미 알아서 조회할 필요 없음
    }

    @Test
    void 초대코드로_참여하면_먼저_방을_찾아_그_번호로_잠근다() {
        lockAlwaysSucceeds();
        Room room = mock(Room.class);
        given(room.getId()).willReturn(ROOM_ID);
        given(roomRepository.findByInviteCode(INVITE_CODE)).willReturn(Optional.of(room));
        RoomJoinRequest request = new RoomJoinRequest(null, INVITE_CODE);

        facade.join(USER_ID, request);

        verify(lockManager).executeWithLock(eq(List.of("lock:room:7", "lock:user:1")), any());
        verify(roomService).join(USER_ID, request);
    }

    @Test
    void 틀린_초대코드는_락_없이_바로_404() {
        given(roomRepository.findByInviteCode("ZZZZZZZZ")).willReturn(Optional.empty());
        RoomJoinRequest request = new RoomJoinRequest(null, "ZZZZZZZZ");

        BusinessException e = assertThrows(BusinessException.class, () -> facade.join(USER_ID, request));

        assertEquals(ErrorCode.INVALID_INVITE_CODE, e.getErrorCode());
        verify(lockManager, never()).executeWithLock(anyList(), any());   // 보호할 방이 없으니 락도 없음
        verify(roomService, never()).join(any(), any());
    }

    @Test
    void roomId와_초대코드가_둘_다_있으면_락_없이_서비스로_넘긴다() {
        RoomJoinRequest request = new RoomJoinRequest(ROOM_ID, INVITE_CODE);

        facade.join(USER_ID, request);

        verify(roomService).join(USER_ID, request);                        // 서비스 첫 줄이 400을 던질 곳
        verify(lockManager, never()).executeWithLock(anyList(), any());
    }

    @Test
    void roomId와_초대코드가_둘_다_없으면_락_없이_서비스로_넘긴다() {
        RoomJoinRequest request = new RoomJoinRequest(null, null);

        facade.join(USER_ID, request);

        verify(roomService).join(USER_ID, request);
        verify(lockManager, never()).executeWithLock(anyList(), any());
    }

    @Test
    void 이미_다른_요청이_락을_잡고_있으면_409이고_서비스는_실행되지_않는다() {
        willThrow(new BusinessException(ErrorCode.REQUEST_IN_PROGRESS))
                .given(lockManager).executeWithLock(anyList(), any());
        RoomJoinRequest request = new RoomJoinRequest(ROOM_ID, null);

        BusinessException e = assertThrows(BusinessException.class, () -> facade.join(USER_ID, request));

        assertEquals(ErrorCode.REQUEST_IN_PROGRESS, e.getErrorCode());
        verify(roomService, never()).join(any(), any());
    }

    // ===== R7 참여 취소 =====

    @Test
    void 참여_취소는_방_락_하나로_감싼다() {
        lockAlwaysSucceeds();

        facade.leave(ROOM_ID, USER_ID);

        verify(lockManager).executeWithLock(eq(List.of("lock:room:7")), any());
        verify(roomService).leave(ROOM_ID, USER_ID);
    }
}