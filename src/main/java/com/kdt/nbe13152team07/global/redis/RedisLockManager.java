package com.kdt.nbe13152team07.global.redis;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;
import java.util.function.Supplier;

// Redis 분산 락 : 같은 방, 같은 사용자에 동시에 들어온 요청 중 하나만 처리, 나머지는 바로 409
// 키 -> lock:room:{roomId}, lock:user:{userId}, 값 -> 락 주인 토큰(UUID), TTL -> 3초
@Component
@RequiredArgsConstructor
public class RedisLockManager {

    // 락 키 접두어 (lock:room:1, lock:user:7 형식)
    private static final String ROOM_KEY_PREFIX = "lock:room:";
    private static final String USER_KEY_PREFIX = "lock:user:";
    // 락 자동 만료 시간 -> 3초 -> 서버가 죽어서 unlock을 못 해도 3초 뒤 자동 해제
    private static final Duration LOCK_TTL = Duration.ofSeconds(3);

    // 락 해제 Lua 스크립트 : 값이 내 토큰과 같을 때만 삭제 (1 반환), 아니면 아무것도 하지 않음 (0 반환)
    // 그냥 delete 하면 내 락이 만료된 뒤 다른 요청이 잡은 락을 지울 수 있음
    private static final RedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then " +      // 키 값을 읽어서 넘긴 토큰과 같은지 비교
            "return redis.call('del', KEYS[1]) " +                        // 같으면 삭제하고 1을 돌려줌
            "else return 0 end",                                          // 다르거나 없으면 0을 돌려줌
            Long.class                                                    // 반환값을 Long으로 받음
    );

    // 문자열 키·값 전용 Redis 도구
    private final StringRedisTemplate stringRedisTemplate;

    // 방 락 키 생성
    public static String roomKey(Long roomId) {
        return ROOM_KEY_PREFIX + roomId;
    }

    // 사용자 락 키 생성
    public static String userKey(Long userId) {
        return USER_KEY_PREFIX + userId;
    }

    // 락 획득 : 키가 없을 때만 내 토큰을 저장 (TTL 3초), 성공하면 토큰 반환 -> unlock 시 필요
    public String tryLock(String key) {

        // 락 주인 표시용 무작위 토큰
        String token = UUID.randomUUID().toString();
        // setIfAbsent = Redis SET NX EX
        Boolean acquired = stringRedisTemplate.opsForValue().setIfAbsent(key, token, LOCK_TTL);

        // 이미 다른 요청이 잡고 있다면 기다리지 않고 바로 409 에러
        if(!Boolean.TRUE.equals(acquired)) {
            throw new BusinessException(ErrorCode.REQUEST_IN_PROGRESS);
        }

        return token;

    }

    // 락 해제 : 내 토큰일 때만 삭제
    // List.of(key) -> KEYS[1], token -> ARGV[1]
    public void unlock(String key, String token) {
        stringRedisTemplate.execute(UNLOCK_SCRIPT, List.of(key), token);
    }

    // 여러 락을 순서대로 잡고 작업 실행 -> 끝나면(성공, 예외 모두) 잡은 락만 역순으로 해제
    // keys 순서 = 락 잡는 순서
    // @Transactional 메서드 바깥에서 호출해야 함 -> 커밋이 끝난 뒤에 락이 풀려야 다른 요청이 커밋 전 데이터를 보지 않음
    public <T> T executeWithLock(List<String> keys, Supplier<T> action) {

        // 지금까지 잡은 락 목록 <키, 토큰> -> 스택으로 사용 (나중에 넣은 것부터 꺼냄)
        Deque<Map.Entry<String, String>> acquired = new ArrayDeque<>();

        try {

            // 하나씩 획득, 실패하면 409 예외 -> 바로 finally로 이동
            for (String key : keys) {
                String token = tryLock(key);
                acquired.push(Map.entry(key, token));
            }

            // 락을 모두 잡은 뒤 실제 작업 실행
            return action.get();

        } finally {

            // 잡은 락만 역순으로 해제
            while (!acquired.isEmpty()) {
                Map.Entry<String, String> lock = acquired.pop();
                unlock(lock.getKey(), lock.getValue());
            }

        }

    }

}
