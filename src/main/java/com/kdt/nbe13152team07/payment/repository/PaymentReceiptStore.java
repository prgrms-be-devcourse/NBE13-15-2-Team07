package com.kdt.nbe13152team07.payment.repository;

import com.kdt.nbe13152team07.payment.dto.PaymentReceiptResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;

// 모의 결제 서버의 재시도로 같은 결제가 두 번 처리되지 않게 막는 Redis 저장소 (X1 승인, X2 취소)
// [추가] Redis가 죽어도 결제 수신 전체가 500으로 멈추지 않게, Redis 오류는 로그만 남기고 넘어간다
//    중복 저장은 DB가 최종으로 막아줌: expense.payment_tx_id UNIQUE(schema.sql) + ExpenseService.recordPayment의 중복 확인
@Component
public class PaymentReceiptStore {

    private static final Logger log = LoggerFactory.getLogger(PaymentReceiptStore.class);

    // 승인(X1)과 취소(X2)는 같은 transactionId로 들어온다.
    // 키를 하나만 쓰면 승인 결과가 남아 있는 10분 동안 취소가 "이미 처리됨"으로 막히므로 키 앞부분을 나눈다.
    public enum Type {
        APPROVE("payment:approve:"),   // X1 승인
        CANCEL("payment:cancel:");    // X2 취소

        private final String prefix;

        Type(String prefix) {
            this.prefix = prefix;
        }
    }

    private static final String PROCESSING = "PROCESSING";
    private static final Duration TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public PaymentReceiptStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }


    // 처음 들어온 결제면 "처리 중" 깃발을 꽂고 true, 이미 처리 중이거나 처리된 결제면 false (재시도 중복 방지)
    public boolean tryStart(Type type, String transactionId) {
        try {
            // 키가 없을 때만 "PROCESSING"을 10분짜리로 저장 (Redis: SET 키 값 NX EX 600)
            Boolean started = redisTemplate.opsForValue()
                    .setIfAbsent(key(type, transactionId), PROCESSING, TTL);
            // null이 와도 false가 되도록 Boolean.TRUE.equals로 비교
            return Boolean.TRUE.equals(started);
        } catch (DataAccessException e) {   // [추가] RedisConnectionFailureException 등
            // Redis 장애: 중복 확인을 건너뛰고 처리를 진행 (중복은 DB 제약이 막음)
            log.warn("Redis 장애로 중복 확인 생략, DB 제약에 맡김: {}", key(type, transactionId), e);
            return true;
        }
    }

    // 처리 결과를 저장 (PROCESSING 깃발을 결과로 덮어씀)
    public void saveResult(Type type, String transactionId, PaymentReceiptResponse receipt) {
        String json = objectMapper.writeValueAsString(receipt);
        try {
            redisTemplate.opsForValue()
                    .set(key(type, transactionId), json, TTL);
        } catch (DataAccessException e) {   // [추가]
            // DB는 이미 커밋됐으므로 응답은 그대로 나가야 함 → 로그만 남김
            log.warn("Redis 결과 저장 실패 (DB는 커밋 완료): {}", key(type, transactionId), e);
        }
    }

    // 저장된 결과 꺼내기. 키가 없거나 아직 처리 중이면 비어 있음
    public Optional<PaymentReceiptResponse> findResult(Type type, String transactionId) {
        String result;
        try {
            result = redisTemplate.opsForValue().get(key(type, transactionId));
        } catch (DataAccessException e) {   // [추가]
            // 중복은 이미 확인됨(tryStart false) → 500 대신 내용 없는 DUPLICATE로 응답되게 빈 값
            log.warn("Redis 결과 조회 실패, 내용 없는 DUPLICATE로 응답: {}", key(type, transactionId), e);
            return Optional.empty();
        }
        if (result == null || result.equals(PROCESSING)) {
            return Optional.empty();
        }
        return Optional.of(objectMapper.readValue(result, PaymentReceiptResponse.class));
    }

    //명세에 없는 부분 추가(처리 도중 실패하면 깃발을 지워서 재시도가 다시 처리될 수 있게)
    public void release(Type type, String transactionId) {
        try {
            redisTemplate.delete(key(type, transactionId));
        } catch (DataAccessException e) {   // [추가]
            // 원래 예외(처리 실패)를 가리지 않도록 삼킴. 못 지운 깃발은 TTL(10분) 뒤 자동 삭제
            log.warn("Redis 깃발 해제 실패 (TTL 지나면 자동 삭제): {}", key(type, transactionId), e);
        }
    }

    // 예) APPROVE + tx_001 → "payment:approve:tx_001", CANCEL + tx_001 → "payment:cancel:tx_001"
    private String key(Type type, String transactionId) {
        return type.prefix + transactionId;
    }

}
