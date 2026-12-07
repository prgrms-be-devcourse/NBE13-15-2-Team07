package com.kdt.mock_pay.Account.Service;

import com.kdt.mock_pay.Account.Repository.AccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 핀테크이용번호(숫자 24자리) 생성기. AccountService.open()에서 통장 개설 때 호출한다.
 *
 * <p>방식: 랜덤 24자리를 만들고 DB에 이미 있는지 확인 → 없으면 사용, 있으면 다시 시도(최대 5회).
 * 5번 연속 겹치는 일은 사실상 없지만, 무한 반복을 막기 위해 횟수를 제한한다.
 */
@Component
@RequiredArgsConstructor
public class FintechUseNumGenerator {

    private static final int LENGTH = 24;       // 번호 길이 (컨트롤러의 \d{24} 검증과 맞춰야 함)
    private static final int MAX_ATTEMPTS = 5;  // 중복 시 재시도 최대 횟수

    private final AccountRepository accountRepository;

    /** 중복되지 않는 번호를 만들어 반환. 모두 실패하면 예외(500). */
    public String generate(){
        for(int attempt = 0; attempt < MAX_ATTEMPTS; attempt++){
            String candiate = randomDigits();

            if(!accountRepository.existsByFintechUseNum(candiate)){
                return candiate;
            }
        }

        throw new IllegalStateException("핀테크이용번호를 만들지 못했습니다.");
    }

    /** 0~9 숫자를 24번 뽑아 이어 붙인 문자열 (앞자리가 0이어도 문자열이라 괜찮음) */
    private String randomDigits(){
        ThreadLocalRandom random = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder();

        for(int i = 0; i < LENGTH; i++){
            sb.append(random.nextInt(10));
        }

        return sb.toString();
    }
}
