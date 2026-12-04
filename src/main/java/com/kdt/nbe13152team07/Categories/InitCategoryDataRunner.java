package com.kdt.nbe13152team07.Categories;
import com.kdt.nbe13152team07.global.config.CacheNames;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Component
public class InitCategoryDataRunner implements ApplicationRunner {
    private final CategoriesRepository categoriesRepository;
    private record Seed(String code,String name,boolean excludable){ }
    private static final List<Seed> list=List.of(
            new Seed("UTILITY",   "공과금",     true),
            new Seed("RENT",      "주거비",     true),
            new Seed("TELECOM",   "통신비",     true),
            new Seed("TRANSPORT", "교통비",     true),
            new Seed("FOOD",      "식비",       true),
            new Seed("CAFE",      "카페비",     true),
            new Seed("SHOPPING",  "쇼핑비",     true),
            new Seed("LIVING",    "생활용품비", true),
            new Seed("ETC", "기타", true)
    );
    @Autowired
    public InitCategoryDataRunner(CategoriesRepository categoriesRepository){
        this.categoriesRepository=categoriesRepository;

    }
    @Override
    @Transactional
    @CacheEvict(cacheNames = {CacheNames.CATEGORIES, CacheNames.ROOM_OPTIONS}, allEntries = true)
    public void run(ApplicationArguments args) throws Exception{
        //카테고리 초기화(카테고리가 없으면 추가)
        for(Seed seed:list){
            if(!categoriesRepository.existsByCode(seed.code())){
                categoriesRepository.save(new Categories(seed.code(),seed.name(),seed.excludable()));
            }
        }

    }

}
