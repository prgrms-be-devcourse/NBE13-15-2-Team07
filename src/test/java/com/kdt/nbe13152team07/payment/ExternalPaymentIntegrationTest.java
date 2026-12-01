package com.kdt.nbe13152team07.payment;

import com.jayway.jsonpath.JsonPath;
import com.kdt.nbe13152team07.Categories.Categories;
import com.kdt.nbe13152team07.Categories.CategoriesRepository;
import com.kdt.nbe13152team07.Expense.Expense;
import com.kdt.nbe13152team07.Expense.ExpenseRepository;
import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.payment.config.PaymentProperties;
import com.kdt.nbe13152team07.payment.entity.PaymentLink;
import com.kdt.nbe13152team07.payment.repository.PaymentLinkRepository;
import com.kdt.nbe13152team07.room.ParticipationRepository;
import com.kdt.nbe13152team07.room.PeriodType;
import com.kdt.nbe13152team07.room.Room;
import com.kdt.nbe13152team07.room.RoomRepository;
import com.kdt.nbe13152team07.room.Visibility;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * mock-pay → 우리 서버 X1·X2 연동 통합 테스트
 *
 * mock-pay 서버를 띄우지 않고, mock-pay가 보내는 요청을 "그대로" 흉내 내서 우리 서버 전체를 통과시킨다.
 * - 요청 본문: mock-pay의 ApprovedPaymentPayload와 같은 모양의 record를 Jackson으로 직렬화
 *   (paidAt = OffsetDateTime → "2026-12-01T15:30:00+09:00" 형식, MockPay 브랜치 README 8장·ApprovedPaymentPayload 기준)
 * - 헤더: X-API-KEY (값은 .env의 PAYMENT_API_KEY → PaymentProperties로 읽음)
 * - X2: 본문·Content-Type 없이 POST (MockPay MerchantClient.sendCanceled와 같음)
 * - 응답 확인: mock-pay는 2xx면 body.result, 4xx·5xx면 body.code를 읽음 (MerchantResponseBody)
 *
 * 실행 환경: 실제 로컬 MySQL(3307)·Redis(6379)를 사용 (PaymentLinkControllerTest와 같음)
 * - DB는 @Transactional로 테스트마다 롤백
 * - Redis는 롤백이 안 되므로 txId를 매번 새로 만들고, 끝나면 쓴 키를 지움
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ExternalPaymentIntegrationTest {

    private static final String X1_URL = "/api/external/payments";
    private static final String X2_URL = "/api/external/payments/{transactionId}/cancel";
    private static final String MCC_CAFE = "5814";   // MerchantCategory: 5814 → CAFE

    /** mock-pay의 ApprovedPaymentPayload와 같은 필드·타입 (본문을 똑같이 만들기 위해) */
    record MockPayPayload(String transactionId, String fintechUseNum, int amount,
                          String merchantName, String merchantCategoryCode, OffsetDateTime paidAt) {
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PaymentProperties paymentProperties;
    @Autowired Clock clock;
    @Autowired StringRedisTemplate redisTemplate;

    @Autowired UserRepository userRepository;
    @Autowired PaymentLinkRepository paymentLinkRepository;
    @Autowired RoomRepository roomRepository;
    @Autowired ParticipationRepository participationRepository;
    @Autowired CategoriesRepository categoriesRepository;
    @Autowired ExpenseRepository expenseRepository;

    private String fintechUseNum;
    private Categories cafe;
    private LocalDateTime now;
    private final List<String> usedTxIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
        cafe = categoriesRepository.findByCode("CAFE")
                .orElseGet(() -> categoriesRepository.save(new Categories("CAFE", "카페", true)));
        fintechUseNum = randomFintechUseNum();
    }

    @AfterEach
    void cleanRedis() {
        // Redis는 DB처럼 롤백되지 않으므로 이 테스트가 만든 키를 직접 지움
        for (String txId : usedTxIds) {
            redisTemplate.delete(List.of("payment:approve:" + txId, "payment:cancel:" + txId));
        }
    }

    // ===================================================================================
    // X1 결제 승인 수신
    // ===================================================================================

    @Test
    void 정상_결제면_200_RECORDED_지출이_한국_시각으로_저장된다() throws Exception {
        givenUserInProgressRoom(Set.of());
        String txId = newTxId();
        LocalDateTime paidAt = now.minusMinutes(5);

        sendX1(payload(txId, paidAt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionId").value(txId))
                .andExpect(jsonPath("$.result").value("RECORDED"))
                .andExpect(jsonPath("$.expenseId").isNumber())
                .andExpect(jsonPath("$.category").value("CAFE"))
                .andExpect(jsonPath("$.excluded").value(false));

        Expense expense = expenseRepository.findByPaymentTxId(txId);
        assertThat(expense).isNotNull();
        assertThat(expense.getAmount()).isEqualTo(4_500);
        assertThat(expense.getMerchantName()).isEqualTo("스타벅스 강남점");
        // "+09:00"으로 보낸 시각이 같은 순간으로 저장됐는지 (9시간 어긋나지 않음)
        assertThat(expense.getSpentAt().toInstant())
                .isEqualTo(paidAt.atZone(clock.getZone()).toInstant());
        assertThat(expense.getCanceledAt()).isNull();
    }

    @Test
    void 제외_카테고리_결제면_excluded_true() throws Exception {
        givenUserInProgressRoom(Set.of(cafe.getId()));
        String txId = newTxId();

        sendX1(payload(txId, now.minusMinutes(5)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("RECORDED"))
                .andExpect(jsonPath("$.excluded").value(true));
    }

    @Test
    void 같은_결제를_다시_보내면_200_DUPLICATE_첫_응답과_같은_내용() throws Exception {
        givenUserInProgressRoom(Set.of());
        String txId = newTxId();
        MockPayPayload payload = payload(txId, now.minusMinutes(5));

        String first = sendX1(payload)
                .andExpect(jsonPath("$.result").value("RECORDED"))
                .andReturn().getResponse().getContentAsString();
        Number expenseId = JsonPath.read(first, "$.expenseId");

        // mock-pay 재시도 (같은 txId)
        sendX1(payload)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("DUPLICATE"))
                .andExpect(jsonPath("$.expenseId").value(expenseId.longValue()))
                .andExpect(jsonPath("$.category").value("CAFE"))
                .andExpect(jsonPath("$.excluded").value(false));

        // 지출은 한 번만 저장됨
        assertThat(expenseRepository.findByPaymentTxId(txId).getId()).isEqualTo(expenseId.longValue());
    }

    @Test
    void 연결_안_된_통장이면_200_IGNORED_NOT_LINKED() throws Exception {
        String txId = newTxId();   // 아무 연결도 만들지 않음

        sendX1(payload(txId, now.minusMinutes(5)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("IGNORED_NOT_LINKED"))
                .andExpect(jsonPath("$.expenseId").doesNotExist());

        assertThat(expenseRepository.findByPaymentTxId(txId)).isNull();
    }

    @Test
    void 진행_중인_챌린지가_없으면_200_IGNORED_NO_ACTIVE_CHALLENGE() throws Exception {
        givenLinkedUser();   // 통장만 연결, 방 참여 없음
        String txId = newTxId();

        sendX1(payload(txId, now.minusMinutes(5)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("IGNORED_NO_ACTIVE_CHALLENGE"));
    }

    @Test
    void 미래_시각이면_400_VALIDATION_ERROR() throws Exception {
        givenUserInProgressRoom(Set.of());
        String txId = newTxId();

        sendX1(payload(txId, now.plusMinutes(10)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 형식이_틀리면_400_VALIDATION_ERROR() throws Exception {
        String txId = newTxId();
        MockPayPayload wrongMcc = new MockPayPayload(txId, fintechUseNum, 4_500, "스타벅스 강남점", "58",
                now.minusMinutes(5).atZone(clock.getZone()).toOffsetDateTime());

        sendX1(wrongMcc)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void API_키가_틀리면_401_INVALID_API_KEY() throws Exception {
        String txId = newTxId();

        mockMvc.perform(post(X1_URL)
                        .header("X-API-KEY", "wrong-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload(txId, now.minusMinutes(5)))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_API_KEY"));
    }

    // ===================================================================================
    // X2 결제 취소 수신
    // ===================================================================================

    @Test
    void 기록된_결제를_취소하면_200_CANCELED_지출에_취소_시각이_남는다() throws Exception {
        givenUserInProgressRoom(Set.of());
        String txId = newTxId();
        sendX1(payload(txId, now.minusMinutes(5))).andExpect(jsonPath("$.result").value("RECORDED"));

        sendX2(txId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionId").value(txId))
                .andExpect(jsonPath("$.result").value("CANCELED"));

        assertThat(expenseRepository.findByPaymentTxId(txId).getCanceledAt()).isNotNull();
    }

    @Test
    void 같은_취소를_다시_보내면_200_DUPLICATE() throws Exception {
        givenUserInProgressRoom(Set.of());
        String txId = newTxId();
        sendX1(payload(txId, now.minusMinutes(5))).andExpect(jsonPath("$.result").value("RECORDED"));
        sendX2(txId).andExpect(jsonPath("$.result").value("CANCELED"));

        sendX2(txId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("DUPLICATE"));
    }

    @Test
    void 기록된_적_없는_거래를_취소하면_200_NOT_RECORDED_망취소() throws Exception {
        // 승인 요청이 우리 서버에 도착하지 못했는데 mock-pay가 망취소를 보낸 경우
        sendX2(newTxId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("NOT_RECORDED"));
    }

    @Test
    void 승인_때_무시된_결제를_취소하면_200_NOT_RECORDED() throws Exception {
        String txId = newTxId();
        sendX1(payload(txId, now.minusMinutes(5)))
                .andExpect(jsonPath("$.result").value("IGNORED_NOT_LINKED"));

        sendX2(txId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("NOT_RECORDED"));
    }

    @Test
    void 취소도_API_키가_틀리면_401_INVALID_API_KEY() throws Exception {
        mockMvc.perform(post(X2_URL, newTxId()).header("X-API-KEY", "wrong-key"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_API_KEY"));
    }

    // ===================================================================================
    // 도우미
    // ===================================================================================

    // mock-pay처럼 보냄: JSON 본문 + X-API-KEY
    private ResultActions sendX1(MockPayPayload payload) throws Exception {
        return mockMvc.perform(post(X1_URL)
                .header("X-API-KEY", paymentProperties.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(payload)));
    }

    // mock-pay처럼 보냄: 본문·Content-Type 없이 X-API-KEY만
    private ResultActions sendX2(String txId) throws Exception {
        return mockMvc.perform(post(X2_URL, txId)
                .header("X-API-KEY", paymentProperties.apiKey()));
    }

    // 카페 4,500원 결제. paidAt은 한국 시각에 +09:00을 붙임 (mock-pay DateTimes.toOffset과 같음)
    private MockPayPayload payload(String txId, LocalDateTime paidAt) {
        return new MockPayPayload(txId, fintechUseNum, 4_500, "스타벅스 강남점", MCC_CAFE,
                paidAt.atZone(clock.getZone()).toOffsetDateTime());
    }

    private String newTxId() {
        String txId = "it_" + UUID.randomUUID();
        usedTxIds.add(txId);
        return txId;
    }

    // 회원 + 통장 연결(ACTIVE)
    private User givenLinkedUser() {
        String suffix = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000));
        User user = userRepository.save(User.create("it" + suffix, "결제IT" + suffix, null, now));
        paymentLinkRepository.save(PaymentLink.link(user, fintechUseNum, now));
        return user;
    }

    // 회원 + 통장 연결 + 진행 중인 방(어제 시작, 7일짜리)에 ACTIVE로 참여
    private void givenUserInProgressRoom(Set<Long> excludedCategoryIds) {
        User user = givenLinkedUser();
        LocalDate start = now.toLocalDate().minusDays(1);
        Room room = new Room("결제 연동 테스트 방", PeriodType.WEEK1, Visibility.PUBLIC, 100_000, 5,
                start, PeriodType.WEEK1.endDateFrom(start), null, excludedCategoryIds);
        room.start();
        roomRepository.save(room);
        participationRepository.save(new Participation(user, room, now.minusDays(2)));
    }

    // 숫자 24자리 (다른 테스트·로컬 데이터와 겹치지 않게 랜덤)
    private static String randomFintechUseNum() {
        StringBuilder sb = new StringBuilder("8");
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 23; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }
}
