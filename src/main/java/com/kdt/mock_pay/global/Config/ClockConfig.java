package com.kdt.mock_pay.global.Config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * 시간 관련 공통 설정.
 *
 * <p>서비스·생성기는 {@code LocalDateTime.now()}를 직접 부르지 않고 여기서 만든 {@link Clock}을 주입받아 쓴다.
 * 그래서 (1) 항상 서울 시간 기준이고, (2) 테스트에서는 고정된 Clock으로 바꿔 끼워 시각을 예측할 수 있다.
 *
 * <p>사용처: PaymentService, AccountService, TransactionIdGenerator, DateTimes
 */
@Configuration
public class ClockConfig {

    /** 이 프로젝트의 기준 시간대. 시각 변환({@code DateTimes.toOffset})에서도 같이 쓴다. */
    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 서울 시간대의 시스템 시계를 스프링 빈으로 등록한다. */
    @Bean
    public Clock clock(){
        return Clock.system(SEOUL);
    }
}
