package com.kdt.mock_pay.Payment.Service;

import com.kdt.mock_pay.Payment.Repository.PaymentRepository;
import com.kdt.mock_pay.global.Util.DateTimes;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 거래 ID 생성기. PaymentService.create()에서 결제를 만들 때 호출한다.
 *
 * <p>형식: {@code tx_20261207_AB12CD34} = "tx_" + 오늘 날짜(yyyyMMdd) + "_" + 랜덤 8자.
 * (컨트롤러의 {@code tx_\d{8}_[A-Z0-9]{8}} 검증과 맞는 형식)
 * 랜덤 문자에서는 헷갈리기 쉬운 문자(I, O, 0, 1)를 뺐다. 중복이면 최대 5번까지 다시 만든다.
 */
@Component
@RequiredArgsConstructor
public class TransactionIdGenerator {

    private static final String CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // I, O, 0, 1 제외
    private static final int RANDOM_LENGTH = 8;
    private static final int MAX_ATTEMPTS = 5;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final PaymentRepository paymentRepository;
    private final Clock clock;

    /** 중복되지 않는 거래 ID를 만들어 반환. 모두 겹치면 예외(500). */
    public String generate(){
        String prefix = String.format("tx_" + DateTimes.now(clock).format(DATE) + "_");

        for(int attempt = 0; attempt < MAX_ATTEMPTS; attempt++){
            String candidate = prefix + randomCode();

            if(!paymentRepository.existsByTransactionId(candidate)){
                return candidate;
            }
        }

        throw new IllegalStateException("거래 ID를 만들지 못했습니ㅏ");
    }

    /** CHARS에서 8글자를 무작위로 뽑아 이어 붙인다. */
    private String randomCode(){
        ThreadLocalRandom random = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder(RANDOM_LENGTH);

        for(int i = 0; i < RANDOM_LENGTH; i++){
            sb.append(CHARS.charAt(random.nextInt(CHARS.length())));
        }

        return sb.toString();
    }
}
