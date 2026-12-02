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

import java.time.Clock;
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

    private PaymentLinkService service;
    private User user;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
        service = new PaymentLinkService(paymentLinkRepository, userRepository, clock, participationService);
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
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.of(activeLink()));

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.ALREADY_LINKED);
            verify(paymentLinkRepository, never()).save(any());
        }

        @Test
        void 다른_사람이_쓰는_번호면_409_FINTECH_NUM_IN_USE() {
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.empty());
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(true);

            assertErrorCode(() -> service.link(USER_ID, request), ErrorCode.FINTECH_NUM_IN_USE);
            verify(paymentLinkRepository, never()).save(any());
        }

        @Test
        void 해제했던_사용자는_기존_행을_되살린다_save_없이_변경감지() {
            PaymentLink revoked = revokedLink();
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.of(revoked));
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false);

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
        void 사용자가_없으면_404_USER_NOT_FOUND() {
            given(paymentLinkRepository.findByUserId(USER_ID)).willReturn(Optional.empty());
            given(paymentLinkRepository.existsByFintechUseNumAndUserIdNot(FINTECH, USER_ID)).willReturn(false);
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
