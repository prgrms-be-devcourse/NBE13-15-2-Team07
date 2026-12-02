package com.kdt.nbe13152team07.payment.service;

import com.kdt.nbe13152team07.Categories.Categories;
import com.kdt.nbe13152team07.Expense.Expense;
import com.kdt.nbe13152team07.Expense.ExpenseCancelResult;
import com.kdt.nbe13152team07.Expense.ExpenseRepository;
import com.kdt.nbe13152team07.Expense.ExpenseService;
import com.kdt.nbe13152team07.Expense.RecordPaymentCommand;
import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.Participation.ParticipationStatus;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.payment.dto.PaymentApprovedRequest;
import com.kdt.nbe13152team07.payment.dto.PaymentReceiptResponse;
import com.kdt.nbe13152team07.payment.dto.ReceiptResult;
import com.kdt.nbe13152team07.payment.entity.PaymentLink;
import com.kdt.nbe13152team07.payment.entity.PaymentLinkStatus;
import com.kdt.nbe13152team07.payment.repository.PaymentLinkRepository;
import com.kdt.nbe13152team07.payment.repository.PaymentReceiptStore;
import com.kdt.nbe13152team07.payment.repository.PaymentReceiptStore.Type;
import com.kdt.nbe13152team07.room.ParticipationRepository;
import com.kdt.nbe13152team07.room.Room;
import com.kdt.nbe13152team07.room.RoomStatus;
import com.kdt.nbe13152team07.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * PaymentReceiveService 단위 테스트 (X1 결제 승인 수신, X2 결제 취소 수신)
 * - DB·Redis 없이 실행: 저장소와 다른 파트 서비스는 가짜(@Mock)
 * - 엔티티(Room, Participation 등)도 mock으로 만들어 필요한 getter만 정해 둠
 *   → 다른 파트의 엔티티 생성자가 바뀌어도 이 테스트는 영향이 적음
 * - 시각은 Clock.fixed로 고정 (팀 규칙: LocalDateTime.now() 대신 Clock)
 *
 * 기준 상황: 방 기간 2026-03-01 ~ 2026-03-07, 지금 = 2026-03-05 12:00 (Asia/Seoul)
 */
@ExtendWith(MockitoExtension.class)
class PaymentReceiveServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate START = LocalDate.of(2026, 3, 1);
    private static final LocalDate END = LocalDate.of(2026, 3, 7);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 3, 5, 12, 0);

    private static final String TX = "tx_20260305_0001";
    private static final String FINTECH = "123456789012345678901234";
    private static final String MCC_CAFE = "5814";
    private static final Long USER_ID = 1L;
    private static final Long PARTICIPATION_ID = 10L;
    private static final Long CATEGORY_ID = 3L;
    private static final Long EXPENSE_ID = 100L;

    @Mock PaymentReceiptStore receiptStore;
    @Mock PaymentLinkRepository paymentLinkRepository;
    @Mock ParticipationRepository participationRepository;
    @Mock CategoryClassifier categoryClassifier;
    @Mock ExpenseService expenseService;
    @Mock ExpenseRepository expenseRepository;

    private PaymentReceiveService service;

    @BeforeEach
    void setUp() {
        service = serviceAt(NOW);
    }

    // 원하는 "지금"으로 서비스를 만든다 (종료일 경계 테스트에서 시각을 바꿀 때 사용)
    private PaymentReceiveService serviceAt(LocalDateTime now) {
        Clock clock = Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL);
        // [수정] DB 작업이 PaymentRecordService로 분리됨 → 진짜 RecordService(안의 저장소는 mock)를 끼워서
        //        기존 테스트들이 "입구(Redis) + DB 로직"을 그대로 함께 검증하게 함
        PaymentRecordService recordService = new PaymentRecordService(paymentLinkRepository,
                participationRepository, categoryClassifier, expenseService, expenseRepository, clock);
        return new PaymentReceiveService(receiptStore, recordService, clock);
    }

    // ===================================================================================
    // [추가] Redis 결과는 DB 커밋이 끝난 "뒤"에만 쓴다
    //    RecordService를 가짜로 두고, 그 호출(= 트랜잭션 + 커밋)이 실패/성공할 때 Redis를 어떻게 다루는지 확인
    // ===================================================================================
    @Nested
    class 커밋_순서 {

        private final PaymentRecordService recordService = mock(PaymentRecordService.class);
        private PaymentReceiveService orderService;

        @BeforeEach
        void setUp() {
            Clock clock = Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
            orderService = new PaymentReceiveService(receiptStore, recordService, clock);
        }

        @Test
        void 커밋이_실패하면_결과를_저장하지_않고_깃발만_지운다() {
            given(receiptStore.tryStart(Type.APPROVE, TX)).willReturn(true);
            // 트랜잭션 커밋 실패도 recordService 호출에서 예외로 올라옴
            given(recordService.record(any(), any())).willThrow(new RuntimeException("commit 실패"));

            assertThatThrownBy(() -> orderService.receive(request(NOW)))
                    .hasMessage("commit 실패");

            // 전에는 커밋 전에 RECORDED를 써 버려서, 롤백돼도 재시도가 DUPLICATE로 막혔음
            verify(receiptStore).release(Type.APPROVE, TX);
            verify(receiptStore, never()).saveResult(any(), anyString(), any());
        }

        @Test
        void 커밋이_끝난_뒤에_결과를_저장한다() {
            PaymentReceiptResponse recorded = PaymentReceiptResponse.recorded(TX, EXPENSE_ID, "CAFE", false);
            given(receiptStore.tryStart(Type.APPROVE, TX)).willReturn(true);
            given(recordService.record(any(), any())).willReturn(recorded);

            orderService.receive(request(NOW));

            // 순서: DB 처리(커밋 포함) → Redis 결과 저장
            InOrder order = inOrder(recordService, receiptStore);
            order.verify(recordService).record(any(), any());
            order.verify(receiptStore).saveResult(Type.APPROVE, TX, recorded);
        }

        @Test
        void 취소도_커밋이_실패하면_결과를_저장하지_않고_깃발만_지운다() {
            given(receiptStore.tryStart(Type.CANCEL, TX)).willReturn(true);
            given(recordService.cancel(TX)).willThrow(new RuntimeException("commit 실패"));

            assertThatThrownBy(() -> orderService.cancel(TX))
                    .hasMessage("commit 실패");

            verify(receiptStore).release(Type.CANCEL, TX);
            verify(receiptStore, never()).saveResult(any(), anyString(), any());
        }
    }

    // ===================================================================================
    // X1 결제 승인 수신
    // ===================================================================================
    @Nested
    class Receive {

        @Test
        void 미래_시각이면_400이고_Redis에_깃발을_꽂지_않는다() {
            PaymentApprovedRequest req = request(NOW.plusMinutes(2));   // 허용 오차 1분 초과

            assertThatThrownBy(() -> service.receive(req))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.VALIDATION_ERROR);

            // 깃발을 꽂았다면 같은 txId가 10분 동안 DUPLICATE로 막힘 → 꽂지 않아야 함
            verify(receiptStore, never()).tryStart(any(), anyString());
        }

        @Test
        void 허용_오차_안의_미래_시각은_통과한다() {
            given(receiptStore.tryStart(Type.APPROVE, TX)).willReturn(true);
            given(paymentLinkRepository.findByFintechUseNumAndStatus(FINTECH, PaymentLinkStatus.ACTIVE))
                    .willReturn(Optional.empty());

            PaymentReceiptResponse res = service.receive(request(NOW.plusSeconds(30)));

            // 400이 아니라 다음 단계(통장 확인)까지 진행됨
            assertThat(res.result()).isEqualTo(ReceiptResult.IGNORED_NOT_LINKED);
        }

        @Test
        void 이미_처리된_결제면_첫_응답_내용에_result만_DUPLICATE() {
            PaymentReceiptResponse first = PaymentReceiptResponse.recorded(TX, EXPENSE_ID, "CAFE", false);
            given(receiptStore.tryStart(Type.APPROVE, TX)).willReturn(false);
            given(receiptStore.findResult(Type.APPROVE, TX)).willReturn(Optional.of(first));

            PaymentReceiptResponse res = service.receive(request(NOW));

            assertThat(res.result()).isEqualTo(ReceiptResult.DUPLICATE);
            assertThat(res.expenseId()).isEqualTo(EXPENSE_ID);
            assertThat(res.category()).isEqualTo("CAFE");
            assertThat(res.excluded()).isFalse();
            verify(expenseService, never()).recordPayment(any());   // 두 번 기록하지 않음
        }

        @Test
        void 아직_처리_중인_결제면_내용_없이_DUPLICATE() {
            given(receiptStore.tryStart(Type.APPROVE, TX)).willReturn(false);
            given(receiptStore.findResult(Type.APPROVE, TX)).willReturn(Optional.empty());

            PaymentReceiptResponse res = service.receive(request(NOW));

            assertThat(res.result()).isEqualTo(ReceiptResult.DUPLICATE);
            assertThat(res.expenseId()).isNull();
            verify(expenseService, never()).recordPayment(any());
        }

        @Test
        void 연결되지_않은_통장이면_IGNORED_NOT_LINKED이고_결과를_저장한다() {
            given(receiptStore.tryStart(Type.APPROVE, TX)).willReturn(true);
            given(paymentLinkRepository.findByFintechUseNumAndStatus(FINTECH, PaymentLinkStatus.ACTIVE))
                    .willReturn(Optional.empty());

            PaymentReceiptResponse res = service.receive(request(NOW));

            assertThat(res.result()).isEqualTo(ReceiptResult.IGNORED_NOT_LINKED);
            verify(receiptStore).saveResult(Type.APPROVE, TX, res);   // 재시도 때 같은 응답을 주기 위해
            verify(expenseService, never()).recordPayment(any());
        }

        @Test
        void 진행_중인_참여가_없으면_IGNORED_NO_ACTIVE_CHALLENGE() {
            givenLinkedUser();
            given(participationRepository.findByActiveUserId(USER_ID)).willReturn(Optional.empty());

            PaymentReceiptResponse res = service.receive(request(NOW));

            assertThat(res.result()).isEqualTo(ReceiptResult.IGNORED_NO_ACTIVE_CHALLENGE);
            verify(expenseService, never()).recordPayment(any());
        }

        @Test
        void 방_기간_밖의_결제면_IGNORED_NO_ACTIVE_CHALLENGE() {
            givenLinkedUser();
            Participation p = participation(room(RoomStatus.IN_PROGRESS, Set.of()));
            given(participationRepository.findByActiveUserId(USER_ID)).willReturn(Optional.of(p));

            // 시작일(3/1) 전날 결제
            PaymentReceiptResponse res = service.receive(request(START.minusDays(1).atTime(23, 59)));

            assertThat(res.result()).isEqualTo(ReceiptResult.IGNORED_NO_ACTIVE_CHALLENGE);
            verify(expenseService, never()).recordPayment(any());
        }

        @Test
        void 정상_결제면_지출을_기록하고_RECORDED() {
            givenLinkedUser();
            Participation p = participation(room(RoomStatus.IN_PROGRESS, Set.of()));
            given(participationRepository.findByActiveUserId(USER_ID)).willReturn(Optional.of(p));
            given(p.getId()).willReturn(PARTICIPATION_ID);
            givenCategory();
            given(expenseService.recordPayment(any())).willReturn(EXPENSE_ID);

            PaymentReceiptResponse res = service.receive(request(NOW));

            assertThat(res.result()).isEqualTo(ReceiptResult.RECORDED);
            assertThat(res.expenseId()).isEqualTo(EXPENSE_ID);
            assertThat(res.category()).isEqualTo("CAFE");
            assertThat(res.excluded()).isFalse();

            // 지출 담당에 넘긴 값 확인
            ArgumentCaptor<RecordPaymentCommand> captor = ArgumentCaptor.forClass(RecordPaymentCommand.class);
            verify(expenseService).recordPayment(captor.capture());
            RecordPaymentCommand cmd = captor.getValue();
            assertThat(cmd.participationId()).isEqualTo(PARTICIPATION_ID);   // 사용자 ID가 아니라 참여 ID
            assertThat(cmd.categoryId()).isEqualTo(CATEGORY_ID);
            assertThat(cmd.amount()).isEqualTo(4_500);
            assertThat(cmd.spentAt()).isEqualTo(NOW);
            assertThat(cmd.paymentTxId()).isEqualTo(TX);

            verify(receiptStore).saveResult(Type.APPROVE, TX, res);
        }

        @Test
        void UTC로_온_결제_시각도_한국_시각으로_바꿔서_기록한다() {
            givenLinkedUser();
            Participation p = participation(room(RoomStatus.IN_PROGRESS, Set.of()));
            given(participationRepository.findByActiveUserId(USER_ID)).willReturn(Optional.of(p));
            given(p.getId()).willReturn(PARTICIPATION_ID);
            givenCategory();
            given(expenseService.recordPayment(any())).willReturn(EXPENSE_ID);

            // 2026-03-05 03:00Z = 한국 시각 12:00 (NOW)
            OffsetDateTime utc = OffsetDateTime.of(2026, 3, 5, 3, 0, 0, 0, ZoneOffset.UTC);
            service.receive(new PaymentApprovedRequest(TX, FINTECH, 4_500, "카페", MCC_CAFE, utc));

            ArgumentCaptor<RecordPaymentCommand> captor = ArgumentCaptor.forClass(RecordPaymentCommand.class);
            verify(expenseService).recordPayment(captor.capture());
            assertThat(captor.getValue().spentAt()).isEqualTo(NOW);   // 03:00이 아니라 12:00
        }

        @Test
        void 종료일_당일_결제도_기록한다() {
            givenLinkedUser();
            Participation p = participation(room(RoomStatus.IN_PROGRESS, Set.of()));
            given(participationRepository.findByActiveUserId(USER_ID)).willReturn(Optional.of(p));
            given(p.getId()).willReturn(PARTICIPATION_ID);
            givenCategory();
            given(expenseService.recordPayment(any())).willReturn(EXPENSE_ID);

            // 지금을 종료일 이후로 두고, 결제 시각은 종료일 23:59
            PaymentReceiptResponse res = serviceAt(END.plusDays(1).atTime(0, 5))
                    .receive(request(END.atTime(23, 59)));

            assertThat(res.result()).isEqualTo(ReceiptResult.RECORDED);
        }

        @Test
        void 제외_카테고리면_excluded_true() {
            givenLinkedUser();
            Participation p = participation(room(RoomStatus.IN_PROGRESS, Set.of(CATEGORY_ID)));
            given(participationRepository.findByActiveUserId(USER_ID)).willReturn(Optional.of(p));
            given(p.getId()).willReturn(PARTICIPATION_ID);
            givenCategory();
            given(expenseService.recordPayment(any())).willReturn(EXPENSE_ID);

            PaymentReceiptResponse res = service.receive(request(NOW));

            assertThat(res.result()).isEqualTo(ReceiptResult.RECORDED);
            assertThat(res.excluded()).isTrue();
        }

        @Test
        void 처리_중_예외가_나면_깃발을_지우고_예외를_그대로_던진다() {
            givenLinkedUser();
            Participation p = participation(room(RoomStatus.IN_PROGRESS, Set.of()));
            given(participationRepository.findByActiveUserId(USER_ID)).willReturn(Optional.of(p));
            given(p.getId()).willReturn(PARTICIPATION_ID);
            givenCategory();
            given(expenseService.recordPayment(any())).willThrow(new RuntimeException("DB 오류"));

            assertThatThrownBy(() -> service.receive(request(NOW)))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessage("DB 오류");

            // 깃발이 남아 있으면 mock-pay 재시도가 10분 동안 DUPLICATE로 막힘
            verify(receiptStore).release(Type.APPROVE, TX);
            verify(receiptStore, never()).saveResult(eq(Type.APPROVE), anyString(), any());
        }
    }

    // ===================================================================================
    // X2 결제 취소 수신
    // ===================================================================================
    @Nested
    class Cancel {

        @Test
        void 진행_중_방의_지출이면_취소하고_CANCELED() {
            given(receiptStore.tryStart(Type.CANCEL, TX)).willReturn(true);
            givenExpenseInRoom();
            given(expenseService.cancelByPaymentTx(TX)).willReturn(ExpenseCancelResult.CANCELED);

            PaymentReceiptResponse res = service.cancel(TX);

            assertThat(res.result()).isEqualTo(ReceiptResult.CANCELED);
            verify(receiptStore).saveResult(Type.CANCEL, TX, res);
        }

        @Test
        void 기록된_적_없는_거래면_NOT_RECORDED이고_지출_취소를_부르지_않는다() {
            given(receiptStore.tryStart(Type.CANCEL, TX)).willReturn(true);
            given(expenseRepository.findByPaymentTxId(TX)).willReturn(null);

            PaymentReceiptResponse res = service.cancel(TX);

            assertThat(res.result()).isEqualTo(ReceiptResult.NOT_RECORDED);
            verify(expenseService, never()).cancelByPaymentTx(anyString());
            verify(receiptStore).saveResult(Type.CANCEL, TX, res);
        }

        @Test
        void 종료일_23시59분59초_취소는_통과한다() {
            given(receiptStore.tryStart(Type.CANCEL, TX)).willReturn(true);
            givenExpenseInRoom();
            given(expenseService.cancelByPaymentTx(TX)).willReturn(ExpenseCancelResult.CANCELED);

            PaymentReceiptResponse res = serviceAt(END.atTime(23, 59, 59)).cancel(TX);

            assertThat(res.result()).isEqualTo(ReceiptResult.CANCELED);
        }

        @Test
        void 종료일_다음_날_0시부터는_409_CHALLENGE_ENDED이고_깃발을_지운다() {
            given(receiptStore.tryStart(Type.CANCEL, TX)).willReturn(true);
            givenExpenseInRoom();

            PaymentReceiveService afterEnd = serviceAt(END.plusDays(1).atStartOfDay());

            assertThatThrownBy(() -> afterEnd.cancel(TX))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.CHALLENGE_ENDED);

            verify(expenseService, never()).cancelByPaymentTx(anyString());   // 취소하지 않음
            verify(receiptStore).release(Type.CANCEL, TX);
        }

        @Test
        void 종료_전인데_방이_진행_중이_아니면_IGNORED_ALREADY_SETTLED() {
            given(receiptStore.tryStart(Type.CANCEL, TX)).willReturn(true);
            givenExpenseInRoom();
            given(expenseService.cancelByPaymentTx(TX)).willReturn(ExpenseCancelResult.ALREADY_SETTLED);

            PaymentReceiptResponse res = service.cancel(TX);

            assertThat(res.result()).isEqualTo(ReceiptResult.IGNORED_ALREADY_SETTLED);
        }

        @Test
        void 이미_처리된_취소면_첫_응답_내용에_result만_DUPLICATE() {
            given(receiptStore.tryStart(Type.CANCEL, TX)).willReturn(false);
            given(receiptStore.findResult(Type.CANCEL, TX))
                    .willReturn(Optional.of(PaymentReceiptResponse.canceled(TX)));

            PaymentReceiptResponse res = service.cancel(TX);

            assertThat(res.result()).isEqualTo(ReceiptResult.DUPLICATE);
            assertThat(res.transactionId()).isEqualTo(TX);
            verify(expenseService, never()).cancelByPaymentTx(anyString());
        }
    }

    // ===================================================================================
    // 도우미
    // ===================================================================================

    // 결제 시각만 바꿔 가며 요청을 만든다
    // mock-pay처럼 한국 시각에 +09:00을 붙여서 보냄 (paidAt은 OffsetDateTime)
    private PaymentApprovedRequest request(LocalDateTime time) {
        return new PaymentApprovedRequest(TX, FINTECH, 4_500, "카페", MCC_CAFE,
                time.atZone(SEOUL).toOffsetDateTime());
    }

    // 통장 → 사용자(USER_ID) 연결
    private void givenLinkedUser() {
        given(receiptStore.tryStart(Type.APPROVE, TX)).willReturn(true);
        User user = mock(User.class);
        given(user.getId()).willReturn(USER_ID);
        PaymentLink link = mock(PaymentLink.class);
        given(link.getUser()).willReturn(user);
        given(paymentLinkRepository.findByFintechUseNumAndStatus(FINTECH, PaymentLinkStatus.ACTIVE))
                .willReturn(Optional.of(link));
    }

    // 업종코드 5814 → CAFE 카테고리
    private void givenCategory() {
        Categories cafe = mock(Categories.class);
        given(cafe.getId()).willReturn(CATEGORY_ID);
        // lenient: 지출 기록 중 예외가 나는 테스트에서는 응답을 만들기 전에 끝나서 getCode를 읽지 않음
        lenient().when(cafe.getCode()).thenReturn("CAFE");
        given(categoryClassifier.classify(MCC_CAFE)).willReturn(cafe);
    }

    // 기간 3/1~3/7 방
    // lenient: 테스트마다 읽는 값이 다름 (예: 기간 밖이면 종료일·제외 카테고리를 읽기 전에 끝남)
    //          → "정해 뒀는데 안 썼다"는 Mockito 엄격 검사(UnnecessaryStubbing)를 이 방 값에만 끔
    private Room room(RoomStatus status, Set<Long> excludedCategoryIds) {
        Room room = mock(Room.class);
        lenient().when(room.getStatus()).thenReturn(status);
        lenient().when(room.getStartDate()).thenReturn(START);
        lenient().when(room.getEndDate()).thenReturn(END);
        lenient().when(room.getExcludedCategoryIds()).thenReturn(excludedCategoryIds);
        return room;
    }

    private Participation participation(Room room) {
        Participation p = mock(Participation.class);
        given(p.getStatus()).willReturn(ParticipationStatus.ACTIVE);
        given(p.getRoom()).willReturn(room);
        return p;
    }

    // X2: txId의 지출 → 참여 → 방(종료일 3/7)
    private void givenExpenseInRoom() {
        Room room = mock(Room.class);
        given(room.getEndDate()).willReturn(END);
        Participation p = mock(Participation.class);
        given(p.getRoom()).willReturn(room);
        Expense expense = mock(Expense.class);
        given(expense.getParticipationId()).willReturn(p);
        given(expenseRepository.findByPaymentTxId(TX)).willReturn(expense);
    }
}
