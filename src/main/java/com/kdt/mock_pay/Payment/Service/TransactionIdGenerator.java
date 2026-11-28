package com.kdt.mock_pay.Payment.Service;

import com.kdt.mock_pay.Payment.Repository.PaymentRepository;
import com.kdt.mock_pay.global.Util.DateTimes;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

@Component
@RequiredArgsConstructor
public class TransactionIdGenerator {

    private static final String CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int RANDOM_LENGTH = 8;
    private static final int MAX_ATTEMPTS = 5;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final PaymentRepository paymentRepository;
    private final Clock clock;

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

    private String randomCode(){
        ThreadLocalRandom random = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder(RANDOM_LENGTH);

        for(int i = 0; i < RANDOM_LENGTH; i++){
            sb.append(CHARS.charAt(random.nextInt(CHARS.length())));
        }

        return sb.toString();
    }
}
