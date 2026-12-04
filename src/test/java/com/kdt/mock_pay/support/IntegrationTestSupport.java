package com.kdt.mock_pay.support;

import com.kdt.mock_pay.Account.Service.AccountService;
import com.kdt.mock_pay.Account.dto.AccountCreateRequest;
import com.kdt.mock_pay.Account.dto.DepositRequest;
import com.kdt.mock_pay.Client.MerchantClient;
import com.kdt.mock_pay.Client.dto.MerchantResponse;
import com.kdt.mock_pay.Client.dto.MerchantResponseBody;
import com.kdt.mock_pay.Payment.Service.PaymentService;
import com.kdt.mock_pay.Payment.dto.PaymentCreateRequest;
import com.kdt.mock_pay.Payment.dto.PaymentResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.MountableFile;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * DB가 필요한 통합 테스트의 공통 부모.
 *
 * - 테스트가 직접 MySQL 8.4 컨테이너를 띄우고(Docker 필요), 실제 DDL(DB/schema.sql)을 적용한다.
 *   로컬 MySQL(3308)·.env 없이 실행되며, 개발 DB를 건드리지 않는다.
 * - 우리 서버 호출(MerchantClient)만 가짜로 바꾼다. 나머지(Service·Repository·SQL·트랜잭션)는 실제다.
 * - ./gradlew integrationTest 로 실행한다. (./gradlew test 에는 포함되지 않는다)
 */
@Tag("integration")
@SpringBootTest(properties = "mock-pay.merchant.api-key=test-key")
public abstract class IntegrationTestSupport {

    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
            .withDatabaseName("mock_pay")
            .withUsername("mock")
            .withPassword("mock")
            .withCommand("--character-set-server=utf8mb4",
                    "--collation-server=utf8mb4_unicode_ci",
                    "--default-time-zone=+09:00")
            // 컨테이너 최초 기동 때 실제 스키마를 그대로 적용 (CHECK·UNIQUE 제약 포함)
            .withCopyFileToContainer(MountableFile.forHostPath("DB/schema.sql"),
                    "/docker-entrypoint-initdb.d/01-schema.sql");

    static {
        MYSQL.start();   // 테스트 클래스들이 컨테이너 하나를 공유 (JVM 종료 시 정리됨)
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> MYSQL.getJdbcUrl() + "?serverTimezone=Asia/Seoul&characterEncoding=UTF-8");
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @MockitoBean
    protected MerchantClient merchantClient;

    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected AccountService accountService;
    @Autowired
    protected PaymentService paymentService;

    @BeforeEach
    void cleanDatabase() {
        // 자식 테이블부터 비운다 (FK 순서)
        jdbc.execute("DELETE FROM mock_delivery");
        jdbc.execute("DELETE FROM mock_ledger");
        jdbc.execute("DELETE FROM mock_payment");
        jdbc.execute("DELETE FROM mock_account");
    }

    // ---- 테스트 데이터 도우미 ----

    protected String openAccount() {
        return accountService.open(new AccountCreateRequest("테스터", null)).fintechUseNum();
    }

    protected String openAccountWithBalance(long balance) {
        String fintechUseNum = openAccount();
        accountService.deposit(fintechUseNum, new DepositRequest(balance));
        return fintechUseNum;
    }

    protected PaymentResponse createPayment(String fintechUseNum, int amount, OffsetDateTime paidAt) {
        return paymentService.create(fintechUseNum,
                new PaymentCreateRequest(amount, "김밥천국", "5812", paidAt));
    }

    protected static OffsetDateTime seoul(int year, int month, int day, int hour, int minute, int second) {
        return OffsetDateTime.of(year, month, day, hour, minute, second, 0, ZoneOffset.ofHours(9));
    }

    protected long balanceOf(String fintechUseNum) {
        return jdbc.queryForObject("SELECT balance FROM mock_account WHERE fintech_use_num = ?",
                Long.class, fintechUseNum);
    }

    protected String statusOf(String transactionId) {
        return jdbc.queryForObject("SELECT status FROM mock_payment WHERE transaction_id = ?",
                String.class, transactionId);
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    // ---- 우리 서버 응답 흉내 ----

    protected static MerchantResponse merchantOk(String result) {
        return MerchantResponse.of(200, new MerchantResponseBody(result, null));
    }

    protected static MerchantResponse merchantError(int httpCode, String code) {
        return MerchantResponse.of(httpCode, new MerchantResponseBody(null, code));
    }
}
