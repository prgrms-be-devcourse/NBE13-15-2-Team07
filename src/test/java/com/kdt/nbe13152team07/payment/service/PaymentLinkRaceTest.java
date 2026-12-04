package com.kdt.nbe13152team07.payment.service;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.payment.client.MockPayAccountClient;
import com.kdt.nbe13152team07.payment.dto.PaymentLinkRequest;
import com.kdt.nbe13152team07.payment.entity.PaymentLinkStatus;
import com.kdt.nbe13152team07.payment.repository.PaymentLinkRepository;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * 통장 연결 동시 요청 통합 테스트 (실제 로컬 MySQL).
 *
 * 두 사용자가 같은 번호를 동시에 연결한다. 가짜 결제 서버가 두 요청이 모두 "확인 단계"에 도착할 때까지
 * 붙잡아 두므로, 두 요청은 빠른 검사를 둘 다 통과한 채 저장 단계에 거의 동시에 들어간다.
 * 결과는 반드시 "하나는 성공, 하나는 409 FINTECH_NUM_IN_USE"여야 한다 (DB 유니크 제약에 걸려도 500이 아니라 409).
 *
 * 일부러 @Transactional을 붙이지 않는다(실제 커밋과 제약 위반이 일어나야 하므로).
 * 대신 만든 사용자를 직접 지운다 (payment_link는 users 삭제 시 CASCADE로 같이 삭제됨).
 */
@SpringBootTest
class PaymentLinkRaceTest {

    @Autowired PaymentLinkService service;
    @Autowired UserRepository userRepository;
    @Autowired PaymentLinkRepository paymentLinkRepository;
    @MockitoBean MockPayAccountClient mockPayAccountClient;

    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        userRepository.deleteAllById(createdUserIds);
    }

    @RepeatedTest(5)
    void 두_사용자가_같은_번호를_동시에_연결하면_하나만_성공하고_나머지는_409() throws Exception {
        String number = randomFintechUseNum();
        User a = newUser();
        User b = newUser();

        // 두 요청이 모두 확인 단계에 도착해야 둘 다 통과시킨다 (= 저장 단계에 동시에 진입)
        CountDownLatch bothArrived = new CountDownLatch(2);
        given(mockPayAccountClient.exists(anyString())).willAnswer(call -> {
            bothArrived.countDown();
            bothArrived.await(5, TimeUnit.SECONDS);
            return true;
        });

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = executor.submit(attempt(a.getId(), number));
            Future<String> second = executor.submit(attempt(b.getId(), number));
            List<String> results = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));

            assertThat(results).containsExactlyInAnyOrder("OK", "FINTECH_NUM_IN_USE");
        } finally {
            executor.shutdownNow();
        }

        // DB에도 그 번호로 연결된 사용자는 정확히 한 명
        boolean aLinked = paymentLinkRepository.existsByUserIdAndStatus(a.getId(), PaymentLinkStatus.ACTIVE);
        boolean bLinked = paymentLinkRepository.existsByUserIdAndStatus(b.getId(), PaymentLinkStatus.ACTIVE);
        assertThat(aLinked ^ bLinked).as("한 명만 연결돼야 한다").isTrue();
    }

    @RepeatedTest(5)
    void 같은_사용자가_동시에_두_번_연결하면_하나만_성공하고_나머지는_409_ALREADY_LINKED() throws Exception {
        User user = newUser();
        String numberA = randomFintechUseNum();
        String numberB = randomFintechUseNum();

        CountDownLatch bothArrived = new CountDownLatch(2);
        given(mockPayAccountClient.exists(anyString())).willAnswer(call -> {
            bothArrived.countDown();
            bothArrived.await(5, TimeUnit.SECONDS);
            return true;
        });

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = executor.submit(attempt(user.getId(), numberA));
            Future<String> second = executor.submit(attempt(user.getId(), numberB));
            List<String> results = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));

            assertThat(results).containsExactlyInAnyOrder("OK", "ALREADY_LINKED");
        } finally {
            executor.shutdownNow();
        }
    }

    // 성공이면 "OK", 비즈니스 예외면 그 에러 코드 이름, 그 밖의 예외(500에 해당)는 클래스 이름을 돌려준다
    private Callable<String> attempt(Long userId, String number) {
        return () -> {
            try {
                service.link(userId, new PaymentLinkRequest(number));
                return "OK";
            } catch (BusinessException e) {
                return e.getErrorCode().name();
            } catch (Exception e) {
                return "UNEXPECTED:" + e.getClass().getSimpleName();
            }
        };
    }

    private User newUser() {
        String suffix = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000));
        User user = userRepository.save(User.create("race" + suffix, "경쟁" + suffix, null, LocalDateTime.now()));
        createdUserIds.add(user.getId());
        return user;
    }

    private static String randomFintechUseNum() {
        StringBuilder sb = new StringBuilder("6");
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 23; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }
}
