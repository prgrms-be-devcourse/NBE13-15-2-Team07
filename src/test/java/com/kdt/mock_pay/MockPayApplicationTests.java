package com.kdt.mock_pay;

import com.kdt.mock_pay.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;

// 스프링 컨텍스트와 JPA 매핑(ddl-auto: validate)이 실제 스키마와 맞는지 확인한다
// 테스트용 MySQL 컨테이너를 쓰므로 DB 없이도 ./gradlew test 가 통과하고, 이 테스트는 integrationTest에서 실행된다
class MockPayApplicationTests extends IntegrationTestSupport {

    @Test
    void contextLoads() {
    }

}
