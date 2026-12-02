package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.global.redis.RedisLockManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/*
 * RoomLockFacade 동시성 테스트 (진짜 Redis + 가짜 RoomService)
 * 확인하는 것: 같은 요청이 "동시에" 두 개 들어오면 락이 하나만 통과시키는지
 *  - RedisLockManager는 실제 로컬 Redis(127.0.0.1:6379)에 SET NX를 보낸다
 *  - RoomService는 Mockito 가짜. join()이 500ms 걸리게 만들어, 첫 요청이 락을 쥐고 있는 동안 두 번째 요청이 오게 한다
 *  - DB(MySQL)와 Spring 컨텍스트는 쓰지 않는다
 * Redis가 꺼져 있으면 실패 대신 "건너뜀(skipped)"으로 처리한다 (Docker kdt-redis를 켜고 실행)
 */
class RoomLockConcurrencyTest {

    private static final Long USER_ID = 1L;
    private static final Long ROOM_ID = 7L;
    private static final Long OTHER_ROOM_ID = 8L;
    private static final long WORK_MILLIS = 500;   // 락 안에서 하는 일에 걸리는 시간 (일부러 느리게)

    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redisTemplate;
    private RoomService roomService;
    private RoomLockFacade facade;

    @BeforeEach
    void setUp() {
        // 1) 로컬 Redis 연결 (Spring Boot가 해 주던 일을 직접)
        connectionFactory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 6379));
        connectionFactory.afterPropertiesSet();
        connectionFactory.start();
        redisTemplate = new StringRedisTemplate(connectionFactory);

        // 2) Redis가 안 켜져 있으면 이 클래스의 테스트는 건너뜀
        assumeTrue(isRedisRunning(), "로컬 Redis(127.0.0.1:6379)가 꺼져 있어 동시성 테스트를 건너뜁니다");

        // 3) 이전 실행에서 남은 락 키 정리 (TTL 3초라 보통은 없음)
        deleteLockKeys();

        // 4) 진짜 락 관리자 + 가짜 서비스로 Facade 조립
        RedisLockManager lockManager = new RedisLockManager(redisTemplate);
        roomService = mock(RoomService.class);
        RoomRepository roomRepository = mock(RoomRepository.class);   // roomId로 참여하므로 쓰이지 않음
        facade = new RoomLockFacade(lockManager, roomService, roomRepository);

        // join()이 불리면 500ms 동안 일하는 척하고 null 반환
        willAnswer(invocation -> {
            Thread.sleep(WORK_MILLIS);
            return null;
        }).given(roomService).join(eq(USER_ID), any());
    }

    @AfterEach
    void tearDown() {
        if (redisTemplate != null && isRedisRunning()) {
            deleteLockKeys();
        }
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @Test
    void 같은_사용자가_같은_방에_동시에_두번_참여하면_하나만_성공하고_하나는_409() throws Exception {
        RoomJoinRequest request = new RoomJoinRequest(ROOM_ID, null);

        List<Throwable> results = runAtSameTime(
                () -> facade.join(USER_ID, request),
                () -> facade.join(USER_ID, request)
        );

        assertResultIsOneSuccessAndOneConflict(results);
        // 409가 난 요청은 tryLock(방 키)에서 끝나 서비스까지 못 간다 → 실제 처리는 1번
        verify(roomService, times(1)).join(eq(USER_ID), any());
    }

    @Test
    void 같은_사용자가_다른_두_방에_동시에_참여하면_사용자_락에서_하나가_409() throws Exception {
        // 방 키는 서로 달라서(room:7, room:8) 둘 다 잡힌다 → 사용자 키(user:1)에서 하나가 막혀야 한다
        List<Throwable> results = runAtSameTime(
                () -> facade.join(USER_ID, new RoomJoinRequest(ROOM_ID, null)),
                () -> facade.join(USER_ID, new RoomJoinRequest(OTHER_ROOM_ID, null))
        );

        assertResultIsOneSuccessAndOneConflict(results);
        verify(roomService, times(1)).join(eq(USER_ID), any());
    }

    @Test
    void 앞_요청이_끝나고_락이_풀린_뒤의_요청은_락을_잡는다() {
        RoomJoinRequest request = new RoomJoinRequest(ROOM_ID, null);

        // 동시가 아니라 차례로 두 번 → finally에서 락이 풀렸으니 두 번째도 409 없이 서비스까지 간다
        facade.join(USER_ID, request);
        facade.join(USER_ID, request);

        verify(roomService, times(2)).join(eq(USER_ID), any());
    }

    // ===== 도우미 =====

    // 작업 두 개를 스레드 두 개에서 "같은 순간에" 출발시키고, 각 결과를 돌려준다
    // 성공이면 null, 예외가 났으면 그 예외
    private List<Throwable> runAtSameTime(Runnable first, Runnable second) throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);   // 두 스레드가 모두 출발선에 섰는지
        CountDownLatch start = new CountDownLatch(1);   // 출발 신호

        List<Future<?>> futures = new ArrayList<>();
        for (Runnable task : List.of(first, second)) {
            futures.add(executor.submit(() -> {
                ready.countDown();   // "나 준비됐어"
                start.await();       // 출발 신호가 올 때까지 대기
                task.run();
                return null;
            }));
        }

        ready.await();       // 두 스레드가 모두 대기 상태가 될 때까지 기다렸다가
        start.countDown();   // 한 번에 출발!

        List<Throwable> results = new ArrayList<>();
        for (Future<?> future : futures) {
            try {
                future.get(5, TimeUnit.SECONDS);
                results.add(null);
            } catch (ExecutionException e) {
                results.add(e.getCause());   // 스레드 안에서 던진 실제 예외
            } catch (Exception e) {
                results.add(e);
            }
        }
        executor.shutdown();
        return results;
    }

    // 결과가 "성공 1개 + 409 REQUEST_IN_PROGRESS 1개"인지 확인
    private void assertResultIsOneSuccessAndOneConflict(List<Throwable> results) {
        long successCount = results.stream().filter(r -> r == null).count();
        List<Throwable> failures = results.stream().filter(r -> r != null).toList();

        assertEquals(1, successCount, "성공은 정확히 1개여야 합니다. 결과: " + results);
        assertEquals(1, failures.size(), "실패는 정확히 1개여야 합니다. 결과: " + results);

        BusinessException conflict = assertInstanceOf(BusinessException.class, failures.get(0));
        assertEquals(ErrorCode.REQUEST_IN_PROGRESS, conflict.getErrorCode());
    }

    private boolean isRedisRunning() {
        try (RedisConnection connection = connectionFactory.getConnection()) {
            return "PONG".equals(connection.ping());
        } catch (Exception e) {
            return false;
        }
    }

    private void deleteLockKeys() {
        redisTemplate.delete(List.of(
                RedisLockManager.roomKey(ROOM_ID),
                RedisLockManager.roomKey(OTHER_ROOM_ID),
                RedisLockManager.userKey(USER_ID)
        ));
    }
}