package com.kdt.nbe13152team07.payment.service;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.payment.dto.PaymentLinkRequest;
import com.kdt.nbe13152team07.payment.dto.PaymentLinkResponse;
import com.kdt.nbe13152team07.payment.entity.PaymentLink;
import com.kdt.nbe13152team07.payment.entity.PaymentLinkStatus;
import com.kdt.nbe13152team07.payment.repository.PaymentLinkRepository;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.function.Executable;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicBoolean;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * PaymentLinkService 단위 테스트 (L1 통장 연결, L2 조회, L3 해제, isLinked)
 * - DB 없이 실행: 저장소는 가짜(@Mock), PaymentLink는 진짜 엔티티 (상태 변경을 직접 확인하려고)
 * - User는 mock (다른 파트 엔티티 생성자가 바뀌어도 영향이 적게)
 * - 시각은 Clock.fixed로 고정 (팀 규칙: LocalDateTime.now() 대신 Clock)
 */
@ExtendWith(MockitoExtension.class)
class PaymentLinkServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 3, 5, 12, 0);
    private static final LocalDateTime BEFORE = LocalDateTime.of(2026, 2, 1, 9, 0);

    private static final Long USER_ID = 1L;
    private static final String FINTECH = "123456789012345678901234";
    private static final String OLD_FINTECH = "111111111111111111111111";

    @Mock PaymentLinkRepository paymentLinkRepository;
    @Mock UserRepository userRepository;
    @Mock com.kdt.nbe13152team07.Participation.ParticipationService participationService;
    @Mock com.kdt.nbe13152team07.payment.client.MockPayAccountClient mockPayAccountClient;

    private PaymentLinkService service;
    private User user;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
        // 트랜잭션 없이 콜백을 그대로 실행 (쓰기 단계의 경계 검증은 별도 테스트에서 한다)
        service = new PaymentLinkService(paymentLinkRepository, userRepository, clock, participationService,
                mockPayAccountClient, TransactionOperations.withoutTransaction());
        user = mock(User.class);
    }

    private PaymentLink activeLink() {
        return PaymentLink.link(user, OLD_FINTECH, BEFORE);
    }

    private PaymentLink revokedLink() {
        PaymentLink link = activeLink();
        link.revoke();
        return link;
    }

    private static void assertErrorCode(Executable call, ErrorCode expected) {
        assertThatThrownBy(call::execute)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }

    @Nested
    class L1_통장_연결 {

        private final PaymentLinkRequest request = new PaymentLinkRequest(FINTECH);

        @Test
        void 처음_연결하면_ACTIVE로_새로_저장한다() {
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.empty());
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false);
            given(mockPayAccountClient.exists(FINTECH)).willReturn(true);
            given(userRepository.findById(USER_ID)).willReturn(Optional.of(user));

            PaymentLinkResponse response = service.link(USER_ID, request);

            ArgumentCaptor<PaymentLink> saved = ArgumentCaptor.forClass(PaymentLink.class);
            verify(paymentLinkRepository).save(saved.capture());
            assertThat(saved.getValue().getUser()).isSameAs(user);
            assertThat(saved.getValue().getFintechUseNum()).isEqualTo(FINTECH);
            assertThat(saved.getValue().getStatus()).isEqualTo(PaymentLinkStatus.ACTIVE);

            assertThat(response.fintechUseNum()).isEqualTo(FINTECH);
            assertThat(response.status()).isEqualTo(PaymentLinkStatus.ACTIVE);
            assertThat(response.linkedAt()).isEqualTo(NOW);   // Clock 기준 시각
        }

        @Test
        void 이미_연결된_통장이_있으면_409_ALREADY_LINKED() {
            given(paymentLinkRepository.existsByUserIdAndStatus(USER_ID, PaymentLinkStatus.ACTIVE)).willReturn(true);

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.ALREADY_LINKED);
            verify(paymentLinkRepository, never()).save(any());
            verify(mockPayAccountClient, never()).exists(any());   // DB로 걸러지는 건 결제 서버까지 안 부름
        }

        @Test
        void 다른_사람이_쓰는_번호면_409_FINTECH_NUM_IN_USE() {
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(true);

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.FINTECH_NUM_IN_USE);
            verify(paymentLinkRepository, never()).save(any());
            verify(mockPayAccountClient, never()).exists(any());
        }

        @Test
        void 해제했던_사용자는_기존_행을_되살린다_save_없이_변경감지() {
            PaymentLink revoked = revokedLink();
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.of(revoked));
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false);
            given(mockPayAccountClient.exists(FINTECH)).willReturn(true);

            PaymentLinkResponse response = service.link(USER_ID, request);

            // 같은 행이 새 번호·ACTIVE·새 연결 시각으로 바뀜
            assertThat(revoked.getStatus()).isEqualTo(PaymentLinkStatus.ACTIVE);
            assertThat(revoked.getFintechUseNum()).isEqualTo(FINTECH);
            assertThat(revoked.getLinkedAt()).isEqualTo(NOW);
            assertThat(response.status()).isEqualTo(PaymentLinkStatus.ACTIVE);

            // user_id 유니크 제약 때문에 새 행을 만들지 않음
            verify(paymentLinkRepository, never()).save(any());
            verify(userRepository, never()).findById(any());
        }

        @Test
        void 결제_서버에_없는_통장이면_404_FINTECH_ACCOUNT_NOT_FOUND_저장하지_않는다() {
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false);
            given(mockPayAccountClient.exists(FINTECH)).willReturn(false);

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.FINTECH_ACCOUNT_NOT_FOUND);
            verify(paymentLinkRepository, never()).save(any());
            verify(userRepository, never()).findById(any());
        }

        @Test
        void 해제했던_사용자도_없는_번호로는_재연결할_수_없다() {
            // 해제 상태라서 ACTIVE 연결은 없음(기본값 false). 결제 서버가 없다고 하면 쓰기 단계까지 가지 않는다
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false);
            given(mockPayAccountClient.exists(FINTECH)).willReturn(false);

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.FINTECH_ACCOUNT_NOT_FOUND);
            verify(paymentLinkRepository, never()).findByUserId(any());   // 해제된 행을 건드리지(되살리지) 않음
            verify(paymentLinkRepository, never()).save(any());
        }

        @Test
        void 결제_서버를_확인할_수_없으면_503_PAYMENT_PROVIDER_UNAVAILABLE_연결하지_않는다() {
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false);
            given(mockPayAccountClient.exists(FINTECH))
                    .willThrow(new BusinessException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE));

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
            verify(paymentLinkRepository, never()).save(any());
        }

        @Test
        void 결제_서버_확인은_트랜잭션_밖에서_하고_저장은_트랜잭션_안에서_한다() {
            // 콜백이 실행되는 동안만 true가 되는 가짜 트랜잭션
            AtomicBoolean inTransaction = new AtomicBoolean(false);
            TransactionOperations tracking = new TransactionOperations() {
                @Override
                public <T> T execute(TransactionCallback<T> action) {
                    inTransaction.set(true);
                    try {
                        return action.doInTransaction(new SimpleTransactionStatus());
                    } finally {
                        inTransaction.set(false);
                    }
                }
            };
            Clock clock = Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
            PaymentLinkService tracked = new PaymentLinkService(paymentLinkRepository, userRepository, clock,
                    participationService, mockPayAccountClient, tracking);

            AtomicBoolean inTxDuringCheck = new AtomicBoolean(true);
            AtomicBoolean inTxDuringSave = new AtomicBoolean(false);
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.empty());
            given(userRepository.findById(USER_ID)).willReturn(Optional.of(user));
            given(mockPayAccountClient.exists(FINTECH)).willAnswer(call -> {
                inTxDuringCheck.set(inTransaction.get());
                return true;
            });
            given(paymentLinkRepository.save(any(PaymentLink.class))).willAnswer(call -> {
                inTxDuringSave.set(inTransaction.get());
                return call.getArgument(0);
            });

            tracked.link(USER_ID, request);

            assertThat(inTxDuringCheck).as("결제 서버를 부르는 동안에는 DB 트랜잭션이 없어야 한다").isFalse();
            assertThat(inTxDuringSave).as("저장은 트랜잭션 안에서").isTrue();
        }

        @Test
        void 결제_서버를_기다리는_사이_다른_사람이_같은_번호를_연결하면_409_저장하지_않는다() {
            // 빠른 검사 때는 비어 있었는데(false), 쓰기 단계에서 다시 보니 이미 쓰고 있음(true)
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false, true);
            given(mockPayAccountClient.exists(FINTECH)).willReturn(true);
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.empty());

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.FINTECH_NUM_IN_USE);
            verify(paymentLinkRepository, never()).save(any());
        }

        // ---- 재검사와 저장 사이 틈에서 DB 유니크 제약에 걸리는 경우 (동시 요청) ----

        private PaymentLinkService serviceWhoseWriteStepFails() {
            TransactionOperations failing = new TransactionOperations() {
                @Override
                public <T> T execute(TransactionCallback<T> action) {
                    throw new DataIntegrityViolationException("Duplicate entry (uk_payment_link_*)");
                }
            };
            Clock clock = Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
            return new PaymentLinkService(paymentLinkRepository, userRepository, clock,
                    participationService, mockPayAccountClient, failing);
        }

        @Test
        void 저장_중_유니크_제약에_걸렸는데_다른_사람이_그_번호를_쓰고_있으면_409_FINTECH_NUM_IN_USE() {
            given(mockPayAccountClient.exists(FINTECH)).willReturn(true);
            // 1차 검사 때는 비어 있었고(false), 제약 위반 뒤에 다시 보니 쓰고 있음(true)
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false, true);

            assertErrorCode(() -> serviceWhoseWriteStepFails().link(USER_ID, request), ErrorCode.FINTECH_NUM_IN_USE);
        }

        @Test
        void 저장_중_유니크_제약에_걸렸는데_본인이_이미_연결돼_있으면_409_ALREADY_LINKED() {
            given(mockPayAccountClient.exists(FINTECH)).willReturn(true);
            // 1차 검사 때는 연결 없음(false), 제약 위반 뒤에 다시 보니 ACTIVE 연결이 생김(true) - 같은 사용자가 두 번 동시에 누름
            given(paymentLinkRepository.existsByUserIdAndStatus(USER_ID, PaymentLinkStatus.ACTIVE)).willReturn(false, true);

            assertErrorCode(() -> serviceWhoseWriteStepFails().link(USER_ID, request), ErrorCode.ALREADY_LINKED);
        }

        @Test
        void 저장_중_예외가_위_두_경우가_아니면_원래_예외를_그대로_올린다() {
            given(mockPayAccountClient.exists(FINTECH)).willReturn(true);

            assertThatThrownBy(() -> serviceWhoseWriteStepFails().link(USER_ID, request))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        @Test
        void 결제_서버를_기다리는_사이_같은_사용자가_다른_통장을_연결하면_409_ALREADY_LINKED() {
            // 빠른 검사 때는 연결 없음, 쓰기 단계에서 보니 이미 ACTIVE 연결이 생김 (동시에 두 번 눌렀을 때)
            given(mockPayAccountClient.exists(FINTECH)).willReturn(true);
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.of(activeLink()));

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.ALREADY_LINKED);
            verify(paymentLinkRepository, never()).save(any());
        }

        @Test
        void 사용자가_없으면_404_USER_NOT_FOUND() {
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.empty());
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false);
            given(mockPayAccountClient.exists(FINTECH)).willReturn(true);
            given(userRepository.findById(USER_ID)).willReturn(Optional.empty());

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.USER_NOT_FOUND);
            verify(paymentLinkRepository, never()).save(any());
        }
    }

    @Nested
    class L2_내_통장_조회 {

        @Test
        void 연결된_통장을_돌려준다() {
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.of(activeLink()));

            PaymentLinkResponse response = service.get(USER_ID);

            assertThat(response.fintechUseNum()).isEqualTo(OLD_FINTECH);
            assertThat(response.status()).isEqualTo(PaymentLinkStatus.ACTIVE);
            assertThat(response.linkedAt()).isEqualTo(BEFORE);
        }

        @Test
        void 연결한_적이_없으면_404_PAYMENT_LINK_NOT_FOUND() {
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.empty());

            assertErrorCode(() -> service.get(USER_ID), ErrorCode.PAYMENT_LINK_NOT_FOUND);
        }

        @Test
        void 해제된_통장만_있으면_404_PAYMENT_LINK_NOT_FOUND() {
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.of(revokedLink()));

            assertErrorCode(() -> service.get(USER_ID), ErrorCode.PAYMENT_LINK_NOT_FOUND);
        }
    }

    @Nested
    class L3_통장_연결_해제 {

        @Test
        void 연결된_통장을_REVOKED로_바꾼다_행은_지우지_않음() {
            PaymentLink active = activeLink();
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.of(active));

            service.unlink(USER_ID);

            assertThat(active.getStatus()).isEqualTo(PaymentLinkStatus.REVOKED);
            assertThat(active.getFintechUseNum()).isNull();   // 번호를 비워야 다른 계정이 같은 번호를 연결 가능
            verify(paymentLinkRepository, never()).delete(any());
        }

        @Test
        void 연결한_적이_없으면_404_PAYMENT_LINK_NOT_FOUND() {
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.empty());

            assertErrorCode(() -> service.unlink(USER_ID), ErrorCode.PAYMENT_LINK_NOT_FOUND);
        }

        @Test
        void 이미_해제됐으면_404_PAYMENT_LINK_NOT_FOUND() {
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.of(revokedLink()));

            assertErrorCode(() -> service.unlink(USER_ID), ErrorCode.PAYMENT_LINK_NOT_FOUND);
        }
    }

    @Nested
    class isLinked_연결_여부 {

        @Test
        void ACTIVE_연결이_있으면_true() {
            given(paymentLinkRepository.existsByUserIdAndStatus(USER_ID, PaymentLinkStatus.ACTIVE)).willReturn(true);

            assertThat(service.isLinked(USER_ID)).isTrue();
        }

        @Test
        void ACTIVE_연결이_없으면_false() {
            given(paymentLinkRepository.existsByUserIdAndStatus(USER_ID, PaymentLinkStatus.ACTIVE)).willReturn(false);

            assertThat(service.isLinked(USER_ID)).isFalse();
        }
    }
}
