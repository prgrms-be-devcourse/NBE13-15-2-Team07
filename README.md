# Mock Pay (모의 결제 서버)

> 2026년 프로그래머스 2차 프로젝트 07팀 (NBE13-15-2-Team07)

우리 서버(가계부 서버)에 **결제 이벤트를 보내 주는 가짜 결제사(핀테크) 서버**입니다.
가짜 통장을 만들고, 입금하고, 결제를 만들어 승인·거절·취소하면서 그 결과를 우리 서버로 전송(X1·X2)합니다.

| 항목 | 내용 |
|---|---|
| 스택 | Java 25, Spring Boot 4.2.0, MySQL 8.4 (Docker) |
| 포트 | 8081 (우리 서버는 8080) |
| 웹 콘솔 | `http://localhost:8081/` |

## 빠른 시작

```bash
cp .env.example .env     # PAYMENT_API_KEY는 우리 서버 payment.api-key와 같게
docker compose up -d     # MySQL
./gradlew bootRun
```

## 문서

상세 내용(API, 승인·취소·망취소 흐름, stub 테스트, 자동 테스트(단위 80개 + DB 통합 15개), 구현 설명)은 [README_mockpay.md](README_mockpay.md)를 참고하세요.
