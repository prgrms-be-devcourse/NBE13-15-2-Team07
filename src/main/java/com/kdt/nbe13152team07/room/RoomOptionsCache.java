package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.Categories.Categories;
import com.kdt.nbe13152team07.Categories.CategoriesRepository;
import com.kdt.nbe13152team07.global.config.CacheNames;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

// R1의 바뀌지 않는 부분만 Redis에 1시간 캐시 (RoomService에서 다른 빈으로 호출해야 캐시가 동작)
@Component
public class RoomOptionsCache {

    private final CategoriesRepository categoriesRepository;

    public RoomOptionsCache(CategoriesRepository categoriesRepository) {
        this.categoriesRepository = categoriesRepository;
    }

    @Cacheable(cacheNames = CacheNames.ROOM_OPTIONS)
    public RoomStaticOptions load() {
        // ① 기간 3개 (WEEK1, WEEK2, WEEK4)
        List<RoomOptionsResponse.Period> periods = new ArrayList<>();
        for (PeriodType type : PeriodType.values()) {
            periods.add(new RoomOptionsResponse.Period(type, type.getDays(), type.getBudgetLimits()));
        }

        // ② 제외할 수 있는 카테고리만
        List<RoomOptionsResponse.ExcludableCategory> excludableCategories = new ArrayList<>();
        for (Categories category : categoriesRepository.findAllByOrderByIdAsc()) {
            if (category.getExcludable()) {
                excludableCategories.add(new RoomOptionsResponse.ExcludableCategory(
                        category.getId(), category.getCode(), category.getName()));
            }
        }

        return new RoomStaticOptions(periods, excludableCategories);
    }
}