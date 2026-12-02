package com.kdt.nbe13152team07.payment.service;

import com.kdt.nbe13152team07.Categories.Categories;
import com.kdt.nbe13152team07.Expense.Expense;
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
import com.kdt.nbe13152team07.room.ParticipationRepository;
import com.kdt.nbe13152team07.room.Room;
import com.kdt.nbe13152team07.room.RoomStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

// [분리] X1·X2의 "DB 작업"만 담당 (원래 PaymentReceiveService 안에 있던 코드)
//    Redis(중복 방지)는 여기서 다루지 않는다
//    → 이 클래스의 메서드가 끝나야 DB 커밋이 되므로, Redis에 결과를 쓰는 건 호출한 쪽(PaymentReceiveService)이
//      "커밋이 끝난 뒤"에 한다. 같은 클래스 안에서 부르면 @Transactional이 안 걸려서 클래스를 나눔
@Service
@Transactional
public class PaymentRecordService {

    private final PaymentLinkRepository paymentLinkRepository;
    private final ParticipationRepository participationRepository;
    private final CategoryClassifier categoryClassifier;
    private final ExpenseService expenseService;
    // 취소할 지출이 어느 방 것인지(종료일) 알기 위해 "읽기만" 함
    // 실제 취소(canceled_at 기록)는 ExpenseService.cancelByPaymentTx(재영님)에 맡김
    private final ExpenseRepository expenseRepository;
    private final Clock clock;

    public PaymentRecordService(PaymentLinkRepository paymentLinkRepository,
                                ParticipationRepository participationRepository,
                                CategoryClassifier categoryClassifier,
                                ExpenseService expenseService,
                                ExpenseRepository expenseRepository,
                                Clock clock) {
        this.paymentLinkRepository = paymentLinkRepository;
        this.participationRepository = participationRepository;
        this.categoryClassifier = categoryClassifier;
        this.expenseService = expenseService;
        this.expenseRepository = expenseRepository;
        this.clock = clock;
    }

    // X1: 통장 → 사용자 → 진행 중 참여 → 카테고리 → 지출 저장
    public PaymentReceiptResponse record(PaymentApprovedRequest req, LocalDateTime paidAt) {
        String txId = req.transactionId();

        // ③ 통장 → 사용자
        Optional<PaymentLink> link = paymentLinkRepository
                .findByFintechUseNumAndStatus(req.fintechUseNum(), PaymentLinkStatus.ACTIVE);
        if (link.isEmpty()) {
            return PaymentReceiptResponse.ignored(txId, ReceiptResult.IGNORED_NOT_LINKED);
        }
        Long userId = link.get().getUser().getId();

        // ④ 사용자 → 진행 중 참여 + 결제 시각이 방 기간 안인지
        Optional<Participation> participation = participationRepository.findByActiveUserId(userId)
                .filter(p -> isRecordable(p, paidAt.toLocalDate()));
        if (participation.isEmpty()) {
            return PaymentReceiptResponse.ignored(txId, ReceiptResult.IGNORED_NO_ACTIVE_CHALLENGE);
        }
        Participation p = participation.get();

        // ⑤ 업종코드 → 카테고리
        Categories category = categoryClassifier.classify(req.merchantCategoryCode());

        // ⑥ 지출 저장 요청 (3번 담당)
        Long expenseId = expenseService.recordPayment(new RecordPaymentCommand(
                p.getId(),
                category.getId(),
                Math.toIntExact(req.amount()),
                req.merchantName(),
                paidAt,
                txId
        ));

        // ⑦ 제외 카테고리인지 계산해서 응답
        boolean excluded = p.getRoom().getExcludedCategoryIds().contains(category.getId());
        return PaymentReceiptResponse.recorded(txId, expenseId, category.getCode(), excluded);
    }

    // X2: 기록 확인 → 종료 여부 → 취소
    // 응답 정리: 정상 취소 200 CANCELED / 기록 없는 거래 200 NOT_RECORDED / 종료일 24:00 이후 409 CHALLENGE_ENDED
    public PaymentReceiptResponse cancel(String txId) {
        // ② 기록된 적 없는 거래 → 200 NOT_RECORDED (승인 때 무시된 결제, 망취소)
        Expense expense = expenseRepository.findByPaymentTxId(txId);   // 없으면 null (재영님 Repository 반환형)
        if (expense == null) {
            return PaymentReceiptResponse.ignored(txId, ReceiptResult.NOT_RECORDED);
        }

        // ③ 종료일 24:00(= 다음 날 00:00)부터는 409 CHALLENGE_ENDED
        //    방 상태로 판단하지 않는 이유: IN_PROGRESS → SETTLING 스케줄러가 아직 없어서 날짜로 직접 비교
        if (isChallengeEnded(expense.getParticipationId().getRoom())) {
            throw new BusinessException(ErrorCode.CHALLENGE_ENDED);
        }

        // ④ 실제 취소는 지출 담당(재영님)에게 → ⑤ 결과를 응답 코드로
        return switch (expenseService.cancelByPaymentTx(txId)) {
            case CANCELED -> PaymentReceiptResponse.canceled(txId);
            // ②에서 이미 걸러서 보통은 오지 않음. 그 사이 지출이 지워진 경우 대비
            case NOT_FOUND -> PaymentReceiptResponse.ignored(txId, ReceiptResult.NOT_RECORDED);
            // ③을 통과했으니 종료 전인데, 방이 진행 중이 아닌 경우 (예: 인원 부족으로 DELETED된 방)
            case ALREADY_SETTLED -> PaymentReceiptResponse.ignored(txId, ReceiptResult.IGNORED_ALREADY_SETTLED);
        };
    }

    // 참여 상태 ACTIVE + 방이 진행 중 + 결제일이 시작일~종료일 사이
    private boolean isRecordable(Participation p, LocalDate paidDate) {
        Room room = p.getRoom();
        return p.getStatus() == ParticipationStatus.ACTIVE
                && room.getStatus() == RoomStatus.IN_PROGRESS
                && !paidDate.isBefore(room.getStartDate())
                && !paidDate.isAfter(room.getEndDate());
    }

    // 지금이 "종료일 다음 날 00:00" 이후인가 (= 종료일 24:00이 지났는가)
    //    결제 시각이 아니라 "취소가 들어온 지금"이 기준
    //    예) 종료일 3/7 → 3/7 23:59:59 취소는 통과, 3/8 00:00:00 취소부터 409
    private boolean isChallengeEnded(Room room) {
        LocalDateTime endExclusive = room.getEndDate().plusDays(1).atStartOfDay();
        return !LocalDateTime.now(clock).isBefore(endExclusive);
    }
}
