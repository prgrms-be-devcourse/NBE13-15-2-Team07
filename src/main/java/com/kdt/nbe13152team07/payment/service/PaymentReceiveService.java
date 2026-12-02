package com.kdt.nbe13152team07.payment.service;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.payment.dto.PaymentApprovedRequest;
import com.kdt.nbe13152team07.payment.dto.PaymentReceiptResponse;
import com.kdt.nbe13152team07.payment.dto.ReceiptResult;
import com.kdt.nbe13152team07.payment.repository.PaymentReceiptStore;
import com.kdt.nbe13152team07.payment.repository.PaymentReceiptStore.Type;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.function.Supplier;

// X1·X2 수신의 입구: 미래 시각 검사 + Redis 중복 방지만 담당
// [수정] @Transactional을 붙이지 않는다. DB 작업은 PaymentRecordService(@Transactional)에 맡김
//    전에는 한 트랜잭션 안에서 Redis에 결과를 먼저 쓰고 메서드가 끝날 때 DB 커밋을 했음
//    → 커밋이 실패하면 DB는 롤백됐는데 Redis엔 "RECORDED/CANCELED"가 남아서 재시도가 DUPLICATE로 막혔음
//    → 이제는 recordService 호출이 끝난 시점 = 커밋 완료 시점이라, 그 뒤에만 Redis에 결과를 씀
@Service
public class PaymentReceiveService {

    // mock-pay와 우리 서버의 시계가 조금 어긋나도 정상 결제가 막히지 않게 허용하는 오차
    // 명세대로 1초도 허용하지 않으려면 Duration.ZERO로 바꾸면 됨
    private static final Duration ALLOWED_CLOCK_SKEW = Duration.ofMinutes(1);

    private final PaymentReceiptStore receiptStore;
    private final PaymentRecordService recordService;   // [분리] DB 작업 담당
    // 현재 시각은 LocalDateTime.now() 대신 Clock으로 구함 (팀 규칙, ClockConfig의 Asia/Seoul 빈)
    private final Clock clock;

    public PaymentReceiveService(PaymentReceiptStore receiptStore,
                                 PaymentRecordService recordService,
                                 Clock clock) {
        this.receiptStore = receiptStore;
        this.recordService = recordService;
        this.clock = clock;
    }

    // X1 승인 결제 수신
    public PaymentReceiptResponse receive(PaymentApprovedRequest req) {
        // 결제 시각을 우리 기준 시간대(Clock = Asia/Seoul)의 LocalDateTime으로 바꿈
        //    Jackson이 OffsetDateTime을 UTC로 바꿔서 줌 (12:30+09:00 → 03:30Z)
        //    → atZoneSameInstant로 "같은 순간의 한국 시각"을 구함
        LocalDateTime paidAt = req.paidAt().atZoneSameInstant(clock.getZone()).toLocalDateTime();

        // ① 미래 시각이면 400. Redis에 깃발을 꽂기 "전에" 거른다
        //    → 먼저 꽂으면 10분 동안 같은 txId가 DUPLICATE로 막혀서 고쳐서 다시 보내도 처리가 안 됨
        validateNotFuture(paidAt);

        return process(Type.APPROVE, req.transactionId(), () -> recordService.record(req, paidAt));
    }

    // X2 승인 취소 수신 (통장·참여·카테고리는 승인 때 확인했으므로 txId만으로 처리)
    public PaymentReceiptResponse cancel(String txId) {
        return process(Type.CANCEL, txId, () -> recordService.cancel(txId));
    }

    // [추가] X1·X2 공통 흐름: 깃발 꽂기 → DB 처리(트랜잭션) → 커밋 성공 시에만 결과 저장 / 실패 시 깃발 해제
    //    전에는 receive·cancel에 똑같이 있던 코드 + save()·saveCancel()을 하나로 합침
    private PaymentReceiptResponse process(Type type, String txId,
                                           Supplier<PaymentReceiptResponse> work) {
        // 중복 확인
        //    - 이미 처리된 결제: 첫 응답 내용 그대로, result만 DUPLICATE
        //    - 아직 처리 중(PROCESSING)이라 저장된 결과가 없음: 내용 없이 DUPLICATE
        if (!receiptStore.tryStart(type, txId)) {
            return receiptStore.findResult(type, txId)
                    .map(PaymentReceiptResponse::asDuplicate)
                    .orElseGet(() -> PaymentReceiptResponse.ignored(txId, ReceiptResult.DUPLICATE));
        }

        PaymentReceiptResponse response;
        try {
            // recordService의 @Transactional은 이 호출이 "끝날 때" 커밋함
            // → 처리 중 예외든 커밋 실패든 전부 여기서 예외로 올라옴
            response = work.get();
        } catch (RuntimeException e) {
            receiptStore.release(type, txId);   // DB가 롤백됐으니 깃발을 지워야 mock-pay 재시도가 다시 처리됨
            throw e;
        }

        // 여기까지 왔다 = DB 커밋 완료 → 이제서야 결과를 Redis에 기록
        receiptStore.saveResult(type, txId, response);
        return response;
    }

    // 결제 시각이 "지금 + 허용 오차"보다 뒤면 400
    //    @PastOrPresent(DTO 검증)를 쓰지 않은 이유: 시스템 시계를 써서 Clock.fixed로 고정할 수 없고 허용 오차도 못 줌
    //    오류 코드: 지금 400은 VALIDATION_ERROR 하나뿐이라 사용. 명세 오류 표에 전용 코드가 있으면 교체
    private void validateNotFuture(LocalDateTime paidAt) {
        LocalDateTime limit = LocalDateTime.now(clock).plus(ALLOWED_CLOCK_SKEW);
        if (paidAt.isAfter(limit)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }
}
