package com.kdt.nbe13152team07.room;

import java.util.List;

// R1 중 캐시하는 부분 (날짜 범위는 날마다 바뀌어서 제외)
public record RoomStaticOptions(
        List<RoomOptionsResponse.Period> periods,
        List<RoomOptionsResponse.ExcludableCategory> excludableCategories
) {
}