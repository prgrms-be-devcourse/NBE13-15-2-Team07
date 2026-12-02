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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

@Service
public class PaymentReceiveService {

    // [추가] mock-pay와 우리 서버의 시계가 조금 어긋나도 정상 결제가 막히지 않게 허용하는 오차
    //        명세대로 1초도 허용하지 않으려면 Duration.ZERO로 바꾸면 됨
    private static final Duration ALLOWED_CLOCK_SKEW = Duration.ofMinutes(1);

    private final PaymentReceiptStore receiptStore;
    private final PaymentLinkRepository paymentLinkRepository;
    private final ParticipationRepository participationRepository;
    private final CategoryClassifier categoryClassifier;
    private final ExpenseService expenseService;
    // [추가: X2] 취소할 지출이 어느 방 것인지(종료일) 알기 위해 "읽기만" 함
    //        팀 약속: 다른 주제의 데이터는 그 주제의 Service·Repository로 읽을 수 있고, 엔티티 수정은 금지
    //        → 실제 취소(canceled_at 기록)는 그대로 ExpenseService.cancelByPaymentTx(재영님)에 맡김
    private final ExpenseRepository expenseRepository;
    // [추가] 현재 시각은 LocalDateTime.now() 대신 Clock으로 구함 (팀 규칙, ClockConfig의 Asia/Seoul 빈)
    //        → 서버 시간대가 UTC여도 한국 시각 기준, 테스트에서 Clock.fixed(...)로 시각 고정 가능
    private final Clock clock;

    public PaymentReceiveService(PaymentReceiptStore receiptStore,
                                 PaymentLinkRepository paymentLinkRepository,
                                 ParticipationRepository participationRepository,
                                 CategoryClassifier categoryClassifier,
                                 ExpenseService expenseService,
                                 ExpenseRepository expenseRepository,   // [추가: X2]
                                 Clock clock) {   // [추가] Clock 주입
        this.receiptStore = receiptStore;
        this.paymentLinkRepository = paymentLinkRepository;
        this.participationRepository = participationRepository;
        this.categoryClassifier = categoryClassifier;
        this.expenseService = expenseService;
        this.expenseRepository = expenseRepository;   // [추가: X2]
        this.clock = clock;   // [추가]
    }

    // X1 승인 결제 수신
    @Transactional
    public PaymentReceiptResponse receive(PaymentApprovedRequest req) {
        String txId = req.transactionId();

        // [수정: paidAt] 결제 시각을 우리 기준 시간대(Clock = Asia/Seoul)의 LocalDateTime으로 바꿈
        //    Jackson이 OffsetDateTime을 UTC로 바꿔서 줌 (12:30+09:00 → 03:30Z)
        //    → toLocalDateTime()만 하면 9시간 어긋나므로 atZoneSameInstant로 "같은 순간의 한국 시각"을 구함
        LocalDateTime paidAt = req.paidAt().atZoneSameInstant(clock.getZone()).toLocalDateTime();

        // [추가] ① 미래 시각이면 400 (명세: "미래 시각은 400")
        //    잘못된 요청이므로 Redis에 깃발을 꽂기 "전에" 거른다
        //    → 먼저 꽂으면 10분 동안 같은 txId가 DUPLICATE로 막혀서 고쳐서 다시 보내도 처리가 안 됨
        validateNotFuture(paidAt);

        // [수정] ② 중복 확인
        //    - 이미 처리된 결제: 첫 응답 내용 그대로, result만 DUPLICATE (명세: "첫 응답과 같은 내용으로 200(DUPLICATE)")
        //      (전에는 저장된 응답을 그대로 돌려줘서 result가 RECORDED 등으로 나갔음)
        //    - 아직 처리 중(PROCESSING)이라 저장된 결과가 없음: 내용 없이 DUPLICATE
        if (!receiptStore.tryStart(Type.APPROVE, txId)) {
            return receiptStore.findResult(Type.APPROVE, txId)
                    .map(PaymentReceiptResponse::asDuplicate)
                    .orElseGet(() -> PaymentReceiptResponse.ignored(txId, ReceiptResult.DUPLICATE));
        }

        try {
            // ③ 통장 → 사용자
            Optional<PaymentLink> link = paymentLinkRepository
                    .findByFintechUseNumAndStatus(req.fintechUseNum(), PaymentLinkStatus.ACTIVE);
            if (link.isEmpty()) {
                return save(txId, PaymentReceiptResponse.ignored(txId, ReceiptResult.IGNORED_NOT_LINKED));
            }
            Long userId = link.get().getUser().getId();

            // ④ 사용자 → 진행 중 참여 + 결제 시각이 방 기간 안인지
            Optional<Participation> participation = participationRepository.findByActiveUserId(userId)
                    .filter(p -> isRecordable(p, paidAt.toLocalDate()));
            if (participation.isEmpty()) {
                return save(txId, PaymentReceiptResponse.ignored(txId, ReceiptResult.IGNORED_NO_ACTIVE_CHALLENGE));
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
            return save(txId, PaymentReceiptResponse.recorded(txId, expenseId, category.getCode(), excluded));

        } catch (RuntimeException e) {
            receiptStore.release(Type.APPROVE, txId);   // 깃발을 지워야 mock-pay 재시도가 다시 처리됨
            throw e;
        }
    }

    // X2 승인 취소 수신
    // 통장·참여·카테고리는 승인 때 이미 확인했으므로 txId만으로 처리한다
    // 응답 정리: 정상 취소 200 CANCELED / 기록 없는 거래 200 NOT_RECORDED / 종료일 24:00 이후 409 CHALLENGE_ENDED
    @Transactional
    public PaymentReceiptResponse cancel(String txId) {

        // [수정] ① 중복 확인: 승인과 다른 키(payment:cancel:)를 써서 승인 결과에 막히지 않음
        //    X1과 같게, 이미 처리된 취소면 첫 응답 내용 그대로 + result만 DUPLICATE
        if (!receiptStore.tryStart(Type.CANCEL, txId)) {
            return receiptStore.findResult(Type.CANCEL, txId)
                    .map(PaymentReceiptResponse::asDuplicate)
                    .orElseGet(() -> PaymentReceiptResponse.ignored(txId, ReceiptResult.DUPLICATE));
        }

        try {
            // [추가] ② 기록된 적 없는 거래 → 200 NOT_RECORDED (명세: "200 NOT_RECORDED (망취소에도 사용)")
            //    - 승인 때 무시된 결제(미연결 통장, 진행 중 방 없음, 기간 밖)라 지출이 없음
            //    - 망취소: 승인 요청이 우리 서버에 도착하지 못했는데 mock-pay가 취소를 보낸 경우
            //    (전에는 이 경우도 CANCELED로 응답했음)
            Expense expense = expenseRepository.findByPaymentTxId(txId);   // 없으면 null (재영님 Repository 반환형)
            if (expense == null) {
                return saveCancel(txId, PaymentReceiptResponse.ignored(txId, ReceiptResult.NOT_RECORDED));
            }

            // [추가] ③ 종료일 24:00(= 다음 날 00:00)부터는 409 CHALLENGE_ENDED (명세: "종료일 24:00 이후 취소는 409")
            //    방 상태로 판단하지 않는 이유: IN_PROGRESS → SETTLING으로 바꾸는 스케줄러가 아직 없어서
            //    종료일이 지나도 방이 IN_PROGRESS로 남아 있음 → 날짜로 직접 비교
            //    예외라서 아래 catch에서 깃발이 지워짐 → 재시도해도 다시 409 (결과가 같으니 문제없음)
            if (isChallengeEnded(expense.getParticipationId().getRoom())) {
                throw new BusinessException(ErrorCode.CHALLENGE_ENDED);
            }

            // ④ 실제 취소는 지출 담당(재영님)에게: canceled_at 기록
            ExpenseCancelResult result = expenseService.cancelByPaymentTx(txId);

            // [수정] ⑤ 결과 → 응답 코드
            PaymentReceiptResponse response = switch (result) {
                case CANCELED -> PaymentReceiptResponse.canceled(txId);
                // ②에서 이미 걸러서 보통은 오지 않음. 그 사이 지출이 지워진 경우 대비
                case NOT_FOUND -> PaymentReceiptResponse.ignored(txId, ReceiptResult.NOT_RECORDED);
                // ③을 통과했으니 종료 전인데, 방이 진행 중이 아닌 경우 (예: 인원 부족으로 DELETED된 방)
                case ALREADY_SETTLED -> PaymentReceiptResponse.ignored(txId, ReceiptResult.IGNORED_ALREADY_SETTLED);
            };
            return saveCancel(txId, response);

        } catch (RuntimeException e) {
            receiptStore.release(Type.CANCEL, txId);   // 깃발을 지워야 mock-pay 재시도가 다시 처리됨
            throw e;
        }
    }

    // [추가] 결제 시각이 "지금 + 허용 오차"보다 뒤면 400
    //    @PastOrPresent(DTO 검증)를 쓰지 않은 이유: 우리 Clock 빈이 아니라 시스템 시계를 써서
    //    테스트에서 Clock.fixed로 시각을 고정할 수 없고, 허용 오차(ALLOWED_CLOCK_SKEW)도 줄 수 없음
    //    오류 코드: 지금 400은 VALIDATION_ERROR 하나뿐이라 사용. 명세 오류 표에 전용 코드가 있으면 교체
    private void validateNotFuture(LocalDateTime paidAt) {
        LocalDateTime limit = LocalDateTime.now(clock).plus(ALLOWED_CLOCK_SKEW);
        if (paidAt.isAfter(limit)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    // 참여 상태 ACTIVE + 방이 진행 중 + 결제일이 시작일~종료일 사이
    private boolean isRecordable(Participation p, LocalDate paidDate) {
        Room room = p.getRoom();
        return p.getStatus() == ParticipationStatus.ACTIVE
                && room.getStatus() == RoomStatus.IN_PROGRESS
                && !paidDate.isBefore(room.getStartDate())
                && !paidDate.isAfter(room.getEndDate());
    }

    // [추가: X2] 지금이 "종료일 다음 날 00:00" 이후인가 (= 종료일 24:00이 지났는가)
    //    결제 시각이 아니라 "취소가 들어온 지금"이 기준 (X2는 본문이 없어서 취소 시각 = 수신 시각)
    //    예) 종료일 3/7 → 3/7 23:59:59 취소는 통과, 3/8 00:00:00 취소부터 409
    private boolean isChallengeEnded(Room room) {
        LocalDateTime endExclusive = room.getEndDate().plusDays(1).atStartOfDay();
        return !LocalDateTime.now(clock).isBefore(endExclusive);
    }

    // X1 결과 저장 (승인 키 payment:approve:)
    private PaymentReceiptResponse save(String txId, PaymentReceiptResponse response) {
        receiptStore.saveResult(Type.APPROVE, txId, response);
        return response;
    }

    // [추가: X2] X2 결과 저장 (취소 키 payment:cancel:) — save()는 APPROVE로 고정이라 따로 만듦
    private PaymentReceiptResponse saveCancel(String txId, PaymentReceiptResponse response) {
        receiptStore.saveResult(Type.CANCEL, txId, response);
        return response;
    }
}
