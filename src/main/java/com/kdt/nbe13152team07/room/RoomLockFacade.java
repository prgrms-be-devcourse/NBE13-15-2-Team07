package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.Participation.ParticipationResponse;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.global.redis.RedisLockManager;
import org.springframework.stereotype.Service;

import java.util.List;

// 방 API 앞에서 Redis 락만 담당한다
// @Transactional을 붙이지 않는다 → 락 안에서 RoomService(@Transactional)가 커밋까지 끝낸 뒤 락이 풀린다
@Service
public class RoomLockFacade {

    private final RedisLockManager lockManager;
    private final RoomService roomService;
    private final RoomRepository roomRepository;

    public RoomLockFacade(RedisLockManager lockManager, RoomService roomService, RoomRepository roomRepository) {
        this.lockManager = lockManager;
        this.roomService = roomService;
        this.roomRepository = roomRepository;
    }

    // R2 방 만들기: 사용자 락
    public RoomCreatedResponse create(Long userId, RoomCreateRequest request) {
        return lockManager.executeWithLock(
                List.of(RedisLockManager.userKey(userId)),
                () -> roomService.create(userId, request)
        );
    }

    // R6 방 참여: 방 락 → 사용자 락
    public ParticipationResponse join(Long userId, RoomJoinRequest request) {
        boolean hasRoomId = request.roomId() != null;
        boolean hasInviteCode = request.inviteCode() != null;

        // 둘 다 있거나 둘 다 없으면 잠글 방을 정할 수 없음 → 락 없이 서비스에 넘겨 400을 받게 함
        if (hasRoomId == hasInviteCode) {
            return roomService.join(userId, request);
        }

        // 잠글 방 번호 알아내기 (초대 코드면 먼저 조회, 없으면 락 없이 바로 404)
        Long roomId;
        if (hasRoomId) {
            roomId = request.roomId();
        } else {
            roomId = roomRepository.findByInviteCode(request.inviteCode())
                    .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INVITE_CODE))
                    .getId();
        }

        return lockManager.executeWithLock(
                List.of(RedisLockManager.roomKey(roomId), RedisLockManager.userKey(userId)),
                () -> roomService.join(userId, request)
        );
    }
    // R7 참여 취소: 방 락 (같은 방의 참여·취소를 한 번에 하나씩)
    public void leave(Long roomId, Long userId) {
        lockManager.executeWithLock(
                List.of(RedisLockManager.roomKey(roomId)),
                () -> {
                    roomService.leave(roomId, userId);
                    return null;
                }
        );
    }
}