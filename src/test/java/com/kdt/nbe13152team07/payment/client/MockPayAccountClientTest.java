package com.kdt.nbe13152team07.payment.client;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * MockPayAccountClient 단위 테스트.
 * 스프링 없이, 진짜 HTTP 서버(JDK 내장)를 임시로 띄워 결제 서버처럼 200/404/500을 돌려준다.
 */
class MockPayAccountClientTest {

    private static final String KNOWN = "111111111111111111111111";
    private static final String UNKNOWN = "222222222222222222222222";
    private static final String BROKEN = "333333333333333333333333";

    private HttpServer server;
    private MockPayAccountClient client;
    private final AtomicReference<String> lastRequest = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mock-pay/accounts/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            lastRequest.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            int status = path.endsWith(KNOWN) ? 200 : path.endsWith(UNKNOWN) ? 404 : 500;
            byte[] body = (status == 200
                    ? "{\"fintechUseNum\":\"" + KNOWN + "\",\"ownerName\":\"Tester\",\"balance\":0}"
                    : "{\"code\":\"X\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        client = new MockPayAccountClient("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void 결제_서버가_200이면_있는_통장() {
        assertThat(client.exists(KNOWN)).isTrue();
    }

    @Test
    void 결제_서버가_404면_없는_통장() {
        assertThat(client.exists(UNKNOWN)).isFalse();
    }

    @Test
    void 통장_조회_API를_번호로_부른다() {
        client.exists(KNOWN);

        // 결제 내역 조회가 아니라 통장 조회(M8)를 부르고, 날짜 같은 쿼리는 붙이지 않는다
        assertThat(lastRequest.get()).isEqualTo("GET /mock-pay/accounts/" + KNOWN);
    }

    @Test
    void 결제_서버가_5xx면_확인할_수_없음_503() {
        assertThatThrownBy(() -> client.exists(BROKEN))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
    }

    @Test
    void 결제_서버에_연결할_수_없으면_확인할_수_없음_503() {
        server.stop(0);   // 서버를 내려서 연결 거부 상황을 만든다

        assertThatThrownBy(() -> client.exists(KNOWN))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
    }
}
