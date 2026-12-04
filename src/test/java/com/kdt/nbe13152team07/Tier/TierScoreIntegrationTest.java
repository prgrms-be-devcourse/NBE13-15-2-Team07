package com.kdt.nbe13152team07.Tier;

import com.kdt.nbe13152team07.Categories.Categories;
import com.kdt.nbe13152team07.Categories.CategoriesRepository;
import com.kdt.nbe13152team07.ChallengeResult.ResultService;
import com.kdt.nbe13152team07.Expense.Expense;
import com.kdt.nbe13152team07.Expense.ExpenseRepository;
import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.Participation.ParticipationService;
import com.kdt.nbe13152team07.payment.entity.PaymentLink;
import com.kdt.nbe13152team07.payment.repository.PaymentLinkRepository;
import com.kdt.nbe13152team07.room.ParticipationRepository;
import com.kdt.nbe13152team07.room.PeriodType;
import com.kdt.nbe13152team07.room.Room;
import com.kdt.nbe13152team07.room.RoomRepository;
import com.kdt.nbe13152team07.room.RoomStatus;
import com.kdt.nbe13152team07.room.Visibility;
import com.kdt.nbe13152team07.user.dto.TierResponse;
import com.kdt.nbe13152team07.user.entity.Tier;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import com.kdt.nbe13152team07.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 티어 점수 반영 통합 테스트 (서비스를 직접 호출, HTTP 없음).
 *
 * 점수가 바뀌는 경로는 두 가지다.
 *  - 포기: ParticipationService.giveUp        → -20 (0 미만으로는 내려가지 않음)
 *  - 정산: ResultService.settleRoom           → 랭킹 대상자에게 20 * (인원 - 순위 + 1) / 인원 (정수 나눗셈)
 * 정산은 스케줄러가 00:01에만 부르므로, 여기서는 settleRoom을 직접 불러 그 시각을 기다리지 않는다.
 *
 * 실행 환경: 로컬 MySQL(3307)을 사용하고, 테스트마다 @Transactional로 롤백한다.
 * 예산 100,000원 방에 3명이 참여하고 지출을 달리해 순위를 만든다.
 */
@SpringBootTest
@Transactional
class TierScoreIntegrationTest {

    private static final int BUDGET = 100_000;

    @Autowired ResultService resultService;
    @Autowired ParticipationService participationService;
    @Autowired UserService userService;
    @Autowired Clock clock;

    @Autowired UserRepository userRepository;
    @Autowired RoomRepository roomRepository;
    @Autowired ParticipationRepository participationRepository;
    @Autowired PaymentLinkRepository paymentLinkRepository;
    @Autowired CategoriesRepository categoriesRepository;
    @Autowired ExpenseRepository expenseRepository;

    private LocalDateTime now;
    private Categories cafe;
    private Room room;

    @BeforeEach
    void setUp() {
        now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
        cafe = categoriesRepository.findByCode("CAFE")
                .orElseGet(() -> categoriesRepository.save(new Categories("CAFE", "카페", true)));
        LocalDate start = now.toLocalDate().minusDays(2);
        room = new Room("티어 점수 테스트 방", PeriodType.WEEK1, Visibility.PUBLIC, BUDGET, 5,
                start, PeriodType.WEEK1.endDateFrom(start), null, Set.of());
        room.start();   // IN_PROGRESS
        roomRepository.save(room);
    }

    // =====================================================================
    // 초기값
    // =====================================================================

    @Test
    @DisplayName("새로 가입한 회원은 0점 BRONZE")
    void newUserStartsAtBronze() {
        User user = newUser(0);

        TierResponse res = userService.findTier(user.getId());

        assertThat(res.score()).isZero();
        assertThat(res.Tier()).isEqualTo(Tier.BRONZE);
    }

    // =====================================================================
    // 정산
    // =====================================================================

    @Test
    @DisplayName("정산: 3명이면 1등 +20, 2등 +13, 3등 +6 (적게 쓴 순)")
    void settleGivesPointsByRank() {
        Participation first = join(newUser(0), 10_000);    // 90,000 절약 → 1등
        Participation second = join(newUser(0), 20_000);   // 80,000 절약 → 2등
        Participation third = join(newUser(0), 30_000);    // 70,000 절약 → 3등

        settle();

        assertThat(scoreOf(first)).isEqualTo(20);    // 20 * 3 / 3
        assertThat(scoreOf(second)).isEqualTo(13);   // 20 * 2 / 3
        assertThat(scoreOf(third)).isEqualTo(6);     // 20 * 1 / 3
    }

    @Test
    @DisplayName("정산: 지출이 같으면 같은 순위, 같은 점수")
    void settleGivesSamePointsOnTie() {
        Participation a = join(newUser(0), 10_000);
        Participation b = join(newUser(0), 10_000);
        Participation c = join(newUser(0), 30_000);

        settle();

        assertThat(scoreOf(a)).isEqualTo(20);   // 공동 1등
        assertThat(scoreOf(b)).isEqualTo(20);
        assertThat(scoreOf(c)).isEqualTo(6);    // 3등 (2등은 비어 있음)
    }

    @Test
    @DisplayName("정산: 기존 점수에 더해진다 (SILVER 경계 30점)")
    void settleAddsToExistingScoreAndCrossesSilver() {
        Participation first = join(newUser(15), 10_000);    // 15 → 35
        join(newUser(0), 20_000);
        join(newUser(0), 30_000);

        settle();

        assertThat(scoreOf(first)).isEqualTo(35);
        assertThat(tierOf(first)).isEqualTo(Tier.SILVER);
    }

    @Test
    @DisplayName("정산: GOLD 경계 90점")
    void settleCrossesGold() {
        Participation first = join(newUser(75), 10_000);    // 75 → 95
        join(newUser(0), 20_000);
        join(newUser(0), 30_000);

        settle();

        assertThat(scoreOf(first)).isEqualTo(95);
        assertThat(tierOf(first)).isEqualTo(Tier.GOLD);
    }

    @Test
    @DisplayName("정산: 예산을 넘긴 사람은 점수를 못 받고, 나머지로만 순위를 매긴다")
    void overBudgetGetsNoPoints() {
        Participation first = join(newUser(0), 10_000);
        Participation second = join(newUser(0), 20_000);
        Participation over = join(newUser(0), BUDGET + 1);   // 예산 초과 → 순위 제외

        settle();

        assertThat(scoreOf(first)).isEqualTo(20);    // 20 * 2 / 2
        assertThat(scoreOf(second)).isEqualTo(10);   // 20 * 1 / 2
        assertThat(scoreOf(over)).isZero();
    }

    @Test
    @DisplayName("정산: 통장 연결이 없는 사람은 점수를 못 받는다")
    void unlinkedGetsNoPoints() {
        Participation first = join(newUser(0), 10_000);
        Participation second = join(newUser(0), 20_000);
        Participation unlinked = joinWithoutLink(newUser(0), 5_000);   // 가장 적게 썼어도 제외

        settle();

        assertThat(scoreOf(unlinked)).isZero();
        assertThat(scoreOf(first)).isEqualTo(20);
        assertThat(scoreOf(second)).isEqualTo(10);
    }

    @Test
    @DisplayName("정산: 취소된 결제는 지출로 치지 않는다")
    void canceledExpenseIsNotCounted() {
        Participation a = join(newUser(0), 10_000);
        Participation b = join(newUser(0), 20_000);
        // b의 90,000원 결제는 취소 → 지출 합계에 들어가지 않으므로 b는 여전히 20,000원
        Expense canceled = new Expense(b, cafe, 90_000, "취소된 결제",
                OffsetDateTime.now(clock).minusHours(1), "tx_" + System.nanoTime());
        canceled.setCanceledAt(OffsetDateTime.now(clock));
        expenseRepository.save(canceled);

        settle();

        assertThat(scoreOf(a)).isEqualTo(20);
        assertThat(scoreOf(b)).isEqualTo(10);
    }

    // =====================================================================
    // 포기
    // =====================================================================

    @Test
    @DisplayName("포기: 20점 차감, 티어도 내려간다 (SILVER 35점 → BRONZE 15점)")
    void giveUpMinus20AndDropsTier() {
        Participation me = join(newUser(35), 10_000);
        join(newUser(0), 20_000);
        join(newUser(0), 30_000);
        assertThat(tierOf(me)).isEqualTo(Tier.SILVER);

        participationService.giveUp(me.getUser().getId());

        assertThat(scoreOf(me)).isEqualTo(15);
        assertThat(tierOf(me)).isEqualTo(Tier.BRONZE);
    }

    @Test
    @DisplayName("포기: 0점에서는 음수가 되지 않고 0 유지")
    void giveUpDoesNotGoBelowZero() {
        Participation me = join(newUser(0), 10_000);
        join(newUser(0), 20_000);
        join(newUser(0), 30_000);

        participationService.giveUp(me.getUser().getId());

        assertThat(scoreOf(me)).isZero();
    }

    @Test
    @DisplayName("포기한 사람은 정산에서 점수를 못 받는다 (포기 -20 뒤 정산해도 그대로)")
    void giveUpThenSettleGivesNoPoints() {
        Participation me = join(newUser(50), 1_000);   // 가장 적게 써서 1등이 될 뻔함
        Participation b = join(newUser(0), 20_000);
        Participation c = join(newUser(0), 30_000);

        participationService.giveUp(me.getUser().getId());   // 50 → 30
        settle();

        assertThat(scoreOf(me)).isEqualTo(30);     // 정산 점수 없음
        assertThat(scoreOf(b)).isEqualTo(20);      // 남은 2명 중 1등: 20 * 2 / 2
        assertThat(scoreOf(c)).isEqualTo(10);
    }

    // =====================================================================
    // 도우미
    // =====================================================================

    // 초기 점수를 가진 회원 (plusPoint로 올림)
    private User newUser(int initialScore) {
        String suffix = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000));
        User user = userRepository.save(User.create("tier" + suffix, "티어IT" + suffix, null, now));
        if (initialScore > 0) {
            user.plusPoint(initialScore);
        }
        return userRepository.save(user);
    }

    // 통장 연결 + 방 참여 + 지출 1건
    private Participation join(User user, int spent) {
        paymentLinkRepository.save(PaymentLink.link(user, randomFintechUseNum(), now));
        return joinWithoutLink(user, spent);
    }

    private Participation joinWithoutLink(User user, int spent) {
        Participation p = participationRepository.save(new Participation(user, room, now.minusDays(2)));
        expenseRepository.save(new Expense(p, cafe, spent, "테스트 가맹점",
                OffsetDateTime.now(clock).minusHours(1), "tx_" + System.nanoTime() + "_" + p.getId()));
        return p;
    }

    // 스케줄러(00:00 마감 → 00:01 정산)가 하는 일을 직접 실행
    private void settle() {
        room.settling();
        roomRepository.save(room);
        resultService.settleRoom(room.getId());
        assertThat(roomRepository.findById(room.getId()).orElseThrow().getStatus())
                .isEqualTo(RoomStatus.SETTLED);
    }

    private int scoreOf(Participation p) {
        return userService.findTier(p.getUser().getId()).score();
    }

    private Tier tierOf(Participation p) {
        return userService.findTier(p.getUser().getId()).Tier();
    }

    private static String randomFintechUseNum() {
        StringBuilder sb = new StringBuilder("7");
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 23; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }
}
