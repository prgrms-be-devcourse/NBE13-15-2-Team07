package com.kdt.nbe13152team07.payment.service;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.payment.dto.PaymentLinkRequest;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 통장 연결(link) 중 결제 서버를 기다리는 동안 DB 커넥션을 잡고 있지 않은지 확인하는 통합 테스트.
 *
 * 느린 가짜 결제 서버(응답 1.5초 지연, 404)를 띄우고, link()가 그 응답을 기다리는 사이에
 * Hikari 풀의 "사용 중 커넥션 수"를 본다. 메서드 전체가 한 트랜잭션이면 이 값이 1이 된다.
 * 일부러 @Transactional을 붙이지 않는다(붙이면 테스트 트랜잭션이 커넥션을 잡아 버린다).
 * 없는 사용자 id와 404 응답을 쓰므로 DB에는 아무것도 쓰지 않는다.
 */
@SpringBootTest
class PaymentLinkConnectionTest {

    private static final long NO_SUCH_USER = 999_999_999L;
    private static final String NUM = "888888888888888888888888";
    private static final long DELAY_MILLIS = 1_500;

    private static HttpServer slowMockPay;
    private static final CountDownLatch requestArrived = new CountDownLatch(1);

    @DynamicPropertySource
    static void mockPayProperties(DynamicPropertyRegistry registry) throws IOException {
        slowMockPay = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slowMockPay.createContext("/", exchange -> {
            requestArrived.countDown();
            try {
                Thread.sleep(DELAY_MILLIS);   // 결제 서버가 느린 상황
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{\"code\":\"ACCOUNT_NOT_FOUND\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(404, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        slowMockPay.start();
        registry.add("payment.mock-pay.base-url", () -> "http://127.0.0.1:" + slowMockPay.getAddress().getPort());
    }

    @AfterAll
    static void stopMockPay() {
        slowMockPay.stop(0);
    }

    @Autowired PaymentLinkService service;
    @Autowired DataSource dataSource;

    @Test
    void 결제_서버를_기다리는_동안_DB_커넥션을_잡고_있지_않다() throws Exception {
        HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();

        // 대조군: 커넥션을 직접 빌리면 "사용 중"이 1이 된다 (측정 방법이 실제로 동작하는지 확인)
        try (Connection ignored = dataSource.getConnection()) {
            assertThat(pool.getActiveConnections()).isEqualTo(1);
        }

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> call = executor.submit(() -> service.link(NO_SUCH_USER, new PaymentLinkRequest(NUM)));

            // 결제 서버에 요청이 도착했다 = link()가 지금 응답을 기다리는 중
            assertThat(requestArrived.await(5, TimeUnit.SECONDS)).isTrue();
            int activeWhileWaiting = pool.getActiveConnections();

            assertThatThrownBy(() -> {
                try {
                    call.get(10, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    throw e.getCause();
                }
            }).isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.FINTECH_ACCOUNT_NOT_FOUND);

            assertThat(activeWhileWaiting)
                    .as("결제 서버 응답을 기다리는 동안 사용 중인 DB 커넥션")
                    .isZero();
        } finally {
            executor.shutdownNow();
        }
    }
}
