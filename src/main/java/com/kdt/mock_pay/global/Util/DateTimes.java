package com.kdt.mock_pay.global.Util;

import com.kdt.mock_pay.global.Config.ClockConfig;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Date;

/**
 * 시각 처리 유틸.
 *
 * <p>규칙: DB에는 서울 기준 {@link LocalDateTime}(초 단위)으로 저장하고,
 * 응답·외부 전송(X1)에서는 "+09:00"이 붙은 {@link OffsetDateTime}으로 내보낸다.
 * 이 두 방향 변환을 한 곳에 모아 두었다.
 */
public class DateTimes {

    /** 정적 메서드만 모아 둔 클래스라 객체를 만들지 못하게 막는다. */
    private DateTimes(){

    }

    /** 주입받은 Clock 기준 현재 시각을 초 단위로 자른 값 (DB 컬럼과 정밀도를 맞추기 위함). */
    public static LocalDateTime now(Clock clock){
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }

    /** DB의 LocalDateTime(서울 기준)을 "+09:00" 포함 OffsetDateTime으로 바꾼다. null이면 null. */
    public static OffsetDateTime toOffset(LocalDateTime dateTime){
        return dateTime == null ? null : dateTime.atZone(ClockConfig.SEOUL).toOffsetDateTime();
    }
}
