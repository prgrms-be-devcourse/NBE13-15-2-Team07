package com.kdt.mock_pay.global.Util;

import com.kdt.mock_pay.global.Config.ClockConfig;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Date;

public class DateTimes {

    private DateTimes(){

    }

    public static LocalDateTime now(Clock clock){
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }

    public static OffsetDateTime toOffset(LocalDateTime dateTime){
        return dateTime == null ? null : dateTime.atZone(ClockConfig.SEOUL).toOffsetDateTime();
    }
}
