package com.kdt.mock_pay;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 모의 결제(Mock Pay) 서버의 시작점.
 *
 * <p>전체 흐름 요약:
 * <pre>
 *  클라이언트(팀 서버/화면)
 *      │  M1~M8 API  (Account·Payment Controller)
 *      ▼
 *  Controller → Service → Repository → DB(MySQL)
 *                  │
 *                  └─ 승인(X1)·취소(X2) 때 MerchantClient가 "우리 서버(가맹점)"로 HTTP 호출
 * </pre>
 *
 * <p>{@code @SpringBootApplication} 하나로 컴포넌트 스캔·자동 설정·설정 클래스 등록이 모두 켜진다.
 */
@SpringBootApplication
public class MockPayApplication {

    public static void main(String[] args) {
        // 서버가 UTC로 떠도 날짜 경계가 밀리지 않도록 JVM 기본 시간대를 서울로 고정
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        SpringApplication.run(MockPayApplication.class, args);
    }

}
