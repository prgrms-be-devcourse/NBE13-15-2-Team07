package com.kdt.mock_pay.Account.Service;

import com.kdt.mock_pay.Account.Repository.AccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

@Component
@RequiredArgsConstructor
public class FintechUseNumGenerator {

    private static final int LENGTH = 24;
    private static final int MAX_ATTEMPTS = 5;

    private final AccountRepository accountRepository;

    public String generate(){
        for(int attempt = 0; attempt < MAX_ATTEMPTS; attempt++){
            String candiate = randomDigits();

            if(!accountRepository.existsByFintechUseNum(candiate)){
                return candiate;
            }
        }

        throw new IllegalStateException("핀테크이용번호를 만들지 못했습니다.");
    }

    private String randomDigits(){
        ThreadLocalRandom random = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder();

        for(int i = 0; i < LENGTH; i++){
            sb.append(random.nextInt(10));
        }

        return sb.toString();
    }
}
