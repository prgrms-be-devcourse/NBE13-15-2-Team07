package com.kdt.nbe13152team07.payment.repository;

import com.kdt.nbe13152team07.payment.dto.PaymentReceiptResponse;
import com.kdt.nbe13152team07.payment.dto.ReceiptResult;
import com.kdt.nbe13152team07.payment.repository.PaymentReceiptStore.Type;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

/**
 * PaymentReceiptStore 단위 테스트 (X1·X2 중복 처리 방지용 Redis 저장소)
 * - Redis 없이 실행: StringRedisTemplate과 opsForValue()는 가짜(@Mock)
 * - ObjectMapper는 진짜 → 응답을 JSON으로 저장했다가 그대로 되살릴 수 있는지까지 확인
 * - 확인하는 것: 키 이름(승인/취소 분리), 값("PROCESSING" / 응답 JSON), TTL 10분
 */
@ExtendWith(MockitoExtension.class)
class PaymentReceiptStoreTest {

    private static final String TX = "tx_001";
    private static final String APPROVE_KEY = "payment:approve:tx_001";
    private static final String CANCEL_KEY = "payment:cancel:tx_001";
    private static final String PROCESSING = "PROCESSING";
    private static final Duration TTL = Duration.ofMinutes(10);

    @Mock StringRedisTemplate redisTemplate;
    @Mock ValueOperations<String, String> valueOps;

    private PaymentReceiptStore store;

    @BeforeEach
    void setUp() {
        store = new PaymentReceiptStore(redisTemplate, JsonMapper.builder().build());
    }

    @Nested
    class tryStart_처리_시작 {

        @BeforeEach
        void setUp() {
            given(redisTemplate.opsForValue()).willReturn(valueOps);
        }

        @Test
        void 처음_온_결제면_PROCESSING을_10분짜리로_꽂고_true() {
            given(valueOps.setIfAbsent(APPROVE_KEY, PROCESSING, TTL)).willReturn(true);

            assertThat(store.tryStart(Type.APPROVE, TX)).isTrue();
            verify(valueOps).setIfAbsent(APPROVE_KEY, PROCESSING, TTL);
        }

        @Test
        void 이미_키가_있으면_false() {
            given(valueOps.setIfAbsent(APPROVE_KEY, PROCESSING, TTL)).willReturn(false);

            assertThat(store.tryStart(Type.APPROVE, TX)).isFalse();
        }

        @Test
        void Redis가_null을_줘도_예외_없이_false() {
            given(valueOps.setIfAbsent(APPROVE_KEY, PROCESSING, TTL)).willReturn(null);

            assertThat(store.tryStart(Type.APPROVE, TX)).isFalse();
        }

        @Test
        void 취소는_승인과_다른_키를_쓴다() {
            // 같은 txId라도 승인 기록 때문에 취소가 막히지 않도록 payment:cancel: 키 사용
            given(valueOps.setIfAbsent(CANCEL_KEY, PROCESSING, TTL)).willReturn(true);

            assertThat(store.tryStart(Type.CANCEL, TX)).isTrue();
            verify(valueOps).setIfAbsent(CANCEL_KEY, PROCESSING, TTL);
        }
    }

    @Nested
    class saveResult_findResult_결과_저장과_조회 {

        @BeforeEach
        void setUp() {
            given(redisTemplate.opsForValue()).willReturn(valueOps);
        }

        @Test
        void 저장한_응답을_그대로_다시_꺼낼_수_있다() {
            PaymentReceiptResponse recorded = PaymentReceiptResponse.recorded(TX, 100L, "FOOD", true);

            // 저장: 같은 키에 JSON을 10분짜리로 덮어씀
            store.saveResult(Type.APPROVE, TX, recorded);
            ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
            verify(valueOps).set(eq(APPROVE_KEY), json.capture(), eq(TTL));
            assertThat(json.getValue()).contains("\"result\":\"RECORDED\"");

            // 조회: 저장된 JSON → 같은 응답 객체
            given(valueOps.get(APPROVE_KEY)).willReturn(json.getValue());
            assertThat(store.findResult(Type.APPROVE, TX)).contains(recorded);
        }

        @Test
        void null_필드가_있는_응답도_그대로_되살린다() {
            PaymentReceiptResponse ignored = PaymentReceiptResponse.ignored(TX, ReceiptResult.IGNORED_NOT_LINKED);

            store.saveResult(Type.APPROVE, TX, ignored);
            ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
            verify(valueOps).set(eq(APPROVE_KEY), json.capture(), eq(TTL));

            given(valueOps.get(APPROVE_KEY)).willReturn(json.getValue());
            assertThat(store.findResult(Type.APPROVE, TX)).contains(ignored);
        }

        @Test
        void 취소_결과는_취소_키에_저장한다() {
            store.saveResult(Type.CANCEL, TX, PaymentReceiptResponse.canceled(TX));

            verify(valueOps).set(eq(CANCEL_KEY), anyString(), eq(TTL));
        }

        @Test
        void 키가_없으면_빈_값() {
            given(valueOps.get(APPROVE_KEY)).willReturn(null);

            assertThat(store.findResult(Type.APPROVE, TX)).isEmpty();
        }

        @Test
        void 아직_처리_중이면_빈_값() {
            given(valueOps.get(APPROVE_KEY)).willReturn(PROCESSING);

            assertThat(store.findResult(Type.APPROVE, TX)).isEmpty();
        }
    }

    @Nested
    class release_깃발_지우기 {

        @Test
        void 승인_키를_지운다() {
            store.release(Type.APPROVE, TX);

            verify(redisTemplate).delete(APPROVE_KEY);
        }

        @Test
        void 취소_키를_지운다() {
            store.release(Type.CANCEL, TX);

            verify(redisTemplate).delete(CANCEL_KEY);
        }
    }

    // [추가] Redis가 죽어도 결제 수신이 500으로 멈추지 않는다 (중복은 DB UNIQUE 제약이 막음)
    @Nested
    class Redis_장애 {

        private final RedisConnectionFailureException down = new RedisConnectionFailureException("Redis down");

        @Test
        void tryStart는_true를_돌려줘서_처리를_진행시킨다() {
            given(redisTemplate.opsForValue()).willReturn(valueOps);
            given(valueOps.setIfAbsent(APPROVE_KEY, PROCESSING, TTL)).willThrow(down);

            assertThat(store.tryStart(Type.APPROVE, TX)).isTrue();
        }

        @Test
        void saveResult는_예외를_던지지_않는다() {
            // DB는 이미 커밋됐으므로 응답은 정상으로 나가야 함
            given(redisTemplate.opsForValue()).willReturn(valueOps);
            willThrow(down).given(valueOps).set(eq(APPROVE_KEY), anyString(), eq(TTL));

            assertThatCode(() -> store.saveResult(Type.APPROVE, TX, PaymentReceiptResponse.canceled(TX)))
                    .doesNotThrowAnyException();
        }

        @Test
        void findResult는_예외_없이_빈_값() {
            // 중복 요청을 처리하다 Redis가 끊겨도 500이 아니라 내용 없는 DUPLICATE로 응답되게
            given(redisTemplate.opsForValue()).willReturn(valueOps);
            given(valueOps.get(APPROVE_KEY)).willThrow(down);

            assertThat(store.findResult(Type.APPROVE, TX)).isEmpty();
        }

        @Test
        void release는_예외를_던지지_않는다() {
            // 원래 처리 실패 예외를 Redis 예외가 가리면 안 됨
            given(redisTemplate.delete(APPROVE_KEY)).willThrow(down);

            assertThatCode(() -> store.release(Type.APPROVE, TX))
                    .doesNotThrowAnyException();
        }
    }
}
