package com.kdt.nbe13152team07.payment.service;

import com.kdt.nbe13152team07.Participation.ParticipationService;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.payment.client.MockPayAccountClient;
import com.kdt.nbe13152team07.payment.dto.PaymentLinkRequest;
import com.kdt.nbe13152team07.payment.dto.PaymentLinkResponse;
import com.kdt.nbe13152team07.payment.entity.PaymentLink;
import com.kdt.nbe13152team07.payment.entity.PaymentLinkStatus;
import com.kdt.nbe13152team07.payment.repository.PaymentLinkRepository;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

// 클래스 수준 @Transactional은 없다: link()가 결제 서버를 기다리는 동안 DB 커넥션을 잡지 않게 하려고
// 트랜잭션이 필요한 메서드(get, unlink, isLinked)에만 각각 붙인다.
@Service
public class PaymentLinkService {

    //Repository 의존성 추가
    private final PaymentLinkRepository paymentLinkRepository;
    private final UserRepository userRepository;
    private final Clock clock;
    private final ParticipationService participationService;
    private final MockPayAccountClient mockPayAccountClient;
    private final TransactionOperations transactionOperations;   // link()의 쓰기 단계만 트랜잭션으로 실행

    public PaymentLinkService(PaymentLinkRepository paymentLinkRepository, UserRepository userRepository, Clock clock,
                              ParticipationService participationService, MockPayAccountClient mockPayAccountClient,
                              TransactionOperations transactionOperations) {
        this.participationService = participationService;
        this.mockPayAccountClient = mockPayAccountClient;
        this.transactionOperations = transactionOperations;
        this.paymentLinkRepository = paymentLinkRepository;
        this.userRepository = userRepository;
        this.clock = clock;
    }

    /*
     * L1 통장 연결. 결제 서버(Mock_Pay) 호출이 느려도 DB 커넥션을 잡고 있지 않도록,
     * 메서드 전체를 한 트랜잭션으로 묶지 않고 세 단계로 나눈다.
     *   1) 빠른 검사 (DB 조회만)          : 걸리면 결제 서버를 부르지 않고 바로 실패
     *   2) 결제 서버 확인 (트랜잭션 밖)    : 없으면 404, 확인 못 하면 503
     *   3) 쓰기 트랜잭션 (검사 다시 + 저장) : 2)를 기다리는 사이 상태가 바뀌었을 수 있어 다시 검사한다
     *
     * 주의: 이 메서드에는 @Transactional을 붙이지 않는다. 클래스 수준 @Transactional도 없앴다.
     *   SUPPORTS 같은 전파 옵션을 붙여도 메서드 범위 동안 영속성 컨텍스트가 묶여서,
     *   1)에서 빌린 DB 커넥션이 메서드가 끝날 때까지 반환되지 않는다(실측으로 확인:
     *   PaymentLinkConnectionTest). 어노테이션이 없으면 1)의 조회마다 커넥션을 바로 반환한다.
     *   (바깥에 트랜잭션이 이미 있으면, 예를 들어 테스트에서는, 그 안에 그대로 참여한다.)
     */
    public PaymentLinkResponse link(Long userId, PaymentLinkRequest request) {
        String fintechUseNum = request.fintechUseNum();

        // 1. 빠른 검사
        if (paymentLinkRepository.existsByUserIdAndStatus(userId, PaymentLinkStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.ALREADY_LINKED);
        }
        if (paymentLinkRepository.existsByFintechUseNumAndUserIdNot(fintechUseNum, userId)) {
            throw new BusinessException(ErrorCode.FINTECH_NUM_IN_USE);
        }

        // 2. 결제 서버(Mock_Pay)에 실제로 있는 통장인지 확인 (트랜잭션 밖)
        if (!mockPayAccountClient.exists(fintechUseNum)) {
            throw new BusinessException(ErrorCode.FINTECH_ACCOUNT_NOT_FOUND);
        }

        // 3. 쓰기 트랜잭션
        try {
            return transactionOperations.execute(status -> saveLink(userId, fintechUseNum));
        } catch (DataIntegrityViolationException e) {
            // 재검사와 저장 사이의 아주 짧은 틈에 다른 요청이 먼저 커밋해서 DB 유니크 제약
            // (uk_payment_link_user, uk_payment_link_fintech)에 걸린 경우. 서버 오류(500) 대신,
            // 먼저 커밋된 쪽 상태를 다시 보고 같은 의미의 409로 돌려준다.
            if (paymentLinkRepository.existsByUserIdAndStatus(userId, PaymentLinkStatus.ACTIVE)) {
                throw new BusinessException(ErrorCode.ALREADY_LINKED);
            }
            if (paymentLinkRepository.existsByFintechUseNumAndUserIdNot(fintechUseNum, userId)) {
                throw new BusinessException(ErrorCode.FINTECH_NUM_IN_USE);
            }
            throw e;   // 위 두 경우가 아니면 다른 원인이므로 그대로 올린다
        }
    }

    // 쓰기 트랜잭션 안에서 실행: 검사를 다시 하고, 재연결 또는 새로 연결한다
    private PaymentLinkResponse saveLink(Long userId, String fintechUseNum) {
        Optional<PaymentLink> found = paymentLinkRepository.findByUserId(userId);

        // 이미 연결된 통장이 있으면 409
        if (found.isPresent() && found.get().isActive()) {
            throw new BusinessException(ErrorCode.ALREADY_LINKED);
        }

        // 다른 사람이 쓰는 번호면 409
        if (paymentLinkRepository.existsByFintechUseNumAndUserIdNot(fintechUseNum, userId)) {
            throw new BusinessException(ErrorCode.FINTECH_NUM_IN_USE);
        }

        // 해제했던 기록이 있으면 재연결
        if (found.isPresent()) {
            PaymentLink paymentLink = found.get();
            paymentLink.relink(fintechUseNum, LocalDateTime.now(clock));
            return PaymentLinkResponse.from(paymentLink);
        }

        // 처음 연결
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        PaymentLink link = PaymentLink.link(user, fintechUseNum, LocalDateTime.now(clock));
        paymentLinkRepository.save(link);
        return PaymentLinkResponse.from(link);
    }

    // L2 조회: 연결된 통장이 없으면 404
    @Transactional(readOnly = true)
    public PaymentLinkResponse get(Long userId) {
        PaymentLink paymentLink = paymentLinkRepository.findByUserId(userId)
                .filter(PaymentLink::isActive)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_LINK_NOT_FOUND));
        return PaymentLinkResponse.from(paymentLink);
    }

    // L3 해제: 연결된 통장이 없으면 404
    @Transactional
    public void unlink(Long userId) {
        PaymentLink paymentLink = paymentLinkRepository.findByUserId(userId)
                .filter(PaymentLink::isActive)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_LINK_NOT_FOUND));
        paymentLink.revoke();
        // 진행 중인 챌린지가 있으면 다시 연결해도 순위에서 제외
        participationService.markRankingExcludedIfInProgress(userId);
    }

    //Linked 확인
    @Transactional(readOnly = true)
    public boolean isLinked(Long userId){
        return paymentLinkRepository.existsByUserIdAndStatus(userId, PaymentLinkStatus.ACTIVE);
    }
}
