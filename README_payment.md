# 결제 연동 파트 (payment)

---

## 1. 파트 소개
- 사용자의 통장을 서비스에 연결하고, 모의 결제 서버(mock-pay)가 보내는 결제 승인·취소를 받아 챌린지 지출로 기록하는 기능입니다.
- 통장 연결 API 3개(L1~L3)와 결제 서버 수신 API 2개(X1·X2), 서버 간 인증(F27)을 구현했습니다.

### 사용 기술
- Spring Web MVC, Spring Data JPA, Validation
- Spring Security (서버 간 인증 필터 `ApiKeyAuthFilter`)
- Spring Data Redis (결제 중복 수신 방지)
- JUnit 5, Mockito, MockMvc

### 패키지 구조 요약

```
src/main/java/com/kdt/nbe13152team07/payment
├── controller
│   ├── PaymentLinkController        # L1~L3 통장 연결·조회·해제 (로그인 사용자)
│   └── ExternalPaymentController    # X1 결제 승인 수신, X2 결제 취소 수신 (mock-pay 전용)
├── service
│   ├── PaymentLinkService           # 1인 1계좌, 재연결, 해제 처리
│   ├── PaymentReceiveService        # X1·X2 입구: 미래 시각 검사 + Redis 중복 방지 (트랜잭션 없음)
│   ├── PaymentRecordService         # X1·X2 DB 작업 (@Transactional): 통장→사용자→참여→카테고리→지출
│   └── CategoryClassifier           # 업종코드(MCC) → 카테고리
├── repository
│   ├── PaymentLinkRepository
│   └── PaymentReceiptStore          # Redis 처리 결과 저장소 (payment:approve:/cancel:{txId}, TTL 10분)
├── entity                           # PaymentLink, PaymentLinkStatus(ACTIVE/REVOKED), MerchantCategory
├── dto                              # 요청·응답 DTO, ReceiptResult(처리 결과 enum)
├── security
│   └── ApiKeyAuthFilter             # F27 X-API-KEY 검사
└── config                           # PaymentProperties(payment.api-key), PaymentConfig
```

## 2. 실행 시 필요한 설정

### 2.1 환경 변수

| 변수 | 설명 | 예시 값 |
|:---|:---|:---|
| `PAYMENT_API_KEY` | mock-pay가 X1·X2 호출 시 `X-API-KEY` 헤더로 보내는 키. mock-pay 쪽 설정과 같아야 함 | `your_payment_api_key` |

- `application.yaml`의 `payment.api-key`가 이 값을 읽습니다.
- 값이 비어 있으면 서버가 시작될 때 바로 실패합니다. (`PaymentProperties`의 `@NotBlank`, 빈 키로 운영되는 것 방지)

### 2.2 Redis

- X1·X2 중복 수신 방지에 Redis를 사용합니다. (`REDIS_HOST`·`REDIS_PORT`, 기본값 `127.0.0.1:6379`)
- Redis가 꺼져 있어도 결제 수신은 멈추지 않습니다. 중복 확인을 건너뛰고 DB의 `uk_expense_payment_tx_id` UNIQUE 제약이 최종으로 막습니다. (5.3 참고)

### 2.3 테이블

`schema.sql`의 `payment_link` 테이블을 사용합니다.

| 제약 | 내용 |
|:---|:---|
| `uk_payment_link_user` | 사용자 1명당 통장 1개 |
| `uk_payment_link_fintech` | 같은 핀테크이용번호를 두 사용자가 연결할 수 없음 |
| `fk_payment_link_user` | 회원 탈퇴 시 연결 정보도 삭제 (`ON DELETE CASCADE`) |

해제는 행을 지우지 않고 `status`를 `REVOKED`로 바꾸며, 다시 연결하면 같은 행을 `ACTIVE`로 되살립니다.

## 3. API

### 3.1 통장 연결 (로그인 사용자, JWT)

| 번호 | 메서드 · 경로 | 정상 응답 | 오류 |
|:---:|:---|:---|:---|
| L1 | `POST /api/payment-links` | 201, 연결 정보 | 400 `VALIDATION_ERROR` (숫자 24자리 아님)<br>409 `ALREADY_LINKED` (이미 연결된 통장 있음)<br>409 `FINTECH_NUM_IN_USE` (다른 사용자가 연결한 번호) |
| L2 | `GET /api/payment-links/me` | 200, 연결 정보 | 404 `PAYMENT_LINK_NOT_FOUND` |
| L3 | `DELETE /api/payment-links/me` | 204 | 404 `PAYMENT_LINK_NOT_FOUND` |

요청 본문(L1): `{"fintechUseNum": "123456789012345678901234"}`<br>
응답: `linkId`, `fintechUseNum`, `status`, `linkedAt`

### 3.2 결제 수신 (mock-pay → 우리 서버, `X-API-KEY`)

| 번호 | 메서드 · 경로 | 설명 |
|:---:|:---|:---|
| X1 | `POST /api/external/payments` | 결제 승인 수신 → 지출 기록 |
| X2 | `POST /api/external/payments/{transactionId}/cancel` | 결제 취소 수신 (본문 없음) |

X1 요청 본문: `transactionId`, `fintechUseNum`, `amount`(1~10,000,000), `merchantName`, `merchantCategoryCode`(숫자 4자리), `paidAt`(`2026-12-03T12:30:00+09:00` 형식)

응답 본문: `transactionId`, `result`, `expenseId`, `category`, `excluded`

| 상황 | 상태 | `result` / `code` |
|:---|:---:|:---|
| 정상 기록 | 200 | `RECORDED` (`excluded`는 방의 제외 카테고리 여부를 계산해서 반환, 저장하지 않음) |
| 같은 `transactionId` 재수신 | 200 | `DUPLICATE` (첫 응답과 같은 내용) |
| 연결되지 않은 통장 | 200 | `IGNORED_NOT_LINKED` |
| 진행 중 챌린지 없음 / 방 기간 밖 결제 | 200 | `IGNORED_NO_ACTIVE_CHALLENGE` |
| 결제 시각이 미래 | 400 | `VALIDATION_ERROR` |
| 정상 취소 | 200 | `CANCELED` |
| 기록된 적 없는 거래의 취소 (승인 때 무시된 결제, 망취소) | 200 | `NOT_RECORDED` |
| 종료일 이전이지만 방이 진행 중이 아님 | 200 | `IGNORED_ALREADY_SETTLED` |
| 종료일 24:00 이후 취소 | 409 | `CHALLENGE_ENDED` |
| API 키 없음 · 틀림 | 401 | `INVALID_API_KEY` |

무시하는 결제도 200으로 응답하는 이유: mock-pay가 4xx·5xx를 받으면 재시도하므로, 처리할 필요가 없는 결제는 정상 응답으로 끝냅니다.

### 3.3 업종코드(MCC) → 카테고리

| MCC | 카테고리 | MCC | 카테고리 |
|:---:|:---|:---:|:---|
| 1111 | UTILITY | 5812 | FOOD |
| 2222 | RENT | 5814 | CAFE |
| 3333 | TELECOM | 5311 | SHOPPING |
| 4444 | TRANSPORT | 5411 | LIVING |
| 그 외 | ETC | | |

## 4. 검증

### 4.1 테스트 실행

```bash
./gradlew test --tests "com.kdt.nbe13152team07.payment.*" --tests "com.kdt.nbe13152team07.paymentLink.*"    # MacOS·Linux
.\gradlew test --tests "com.kdt.nbe13152team07.payment.*" --tests "com.kdt.nbe13152team07.paymentLink.*"    # Windows
```

- 단위 테스트(Mockito)는 DB·Redis 없이 실행됩니다.
- `ExternalPaymentIntegrationTest`, `PaymentLinkControllerTest`는 `@SpringBootTest`로 로컬 MySQL·Redis를 사용합니다. DB는 테스트마다 롤백되고, Redis는 테스트가 쓴 키를 지웁니다.

| 테스트 | 종류 | 개수 | 확인 내용 |
|:---|:---|:---:|:---|
| `PaymentLinkServiceTest` | 단위 | 13 | L1~L3: 첫 연결, 409 `ALREADY_LINKED`·`FINTECH_NUM_IN_USE`, 해제 후 재연결 시 기존 행 재사용, 404 `PAYMENT_LINK_NOT_FOUND`, `isLinked` |
| `PaymentLinkControllerTest` | 통합 | 7 | L1~L3 HTTP 흐름: 201 / 409 / 400(24자리 아님) / 200 / 204 후 404 / 해제 후 재연결 201 |
| `PaymentReceiveServiceTest` | 단위 | 21 | X1·X2 분기 전체, 커밋 실패 시 Redis 결과 미저장, 시각 경계값 (4.2 참고) |
| `PaymentReceiptStoreTest` | 단위 | 14 | Redis 키 분리(승인/취소), TTL 10분, 결과 저장·복원, Redis 장애 시 예외 없음 |
| `ApiKeyAuthFilterTest` | 단위 | 7 | 올바른 키 통과, 헤더 없음·틀림·빈 값·앞부분만 일치 시 401, 외부 API가 아닌 주소는 필터 건너뜀 |
| `ExternalPaymentIntegrationTest` | 통합 | 13 | mock-pay가 보내는 요청 형식 그대로 X1·X2 호출: `RECORDED`·`DUPLICATE`·`IGNORED_*`·`CANCELED`·`NOT_RECORDED`·400·401 |

### 4.2 시각 경계값 확인 방법

서비스는 `LocalDateTime.now()` 대신 주입받은 `Clock`(서울 기준)으로 현재 시각을 구하므로, 테스트에서 `Clock.fixed`로 시각을 고정해 검증합니다.

| 구분 | 입력 | 결과 |
|:---|:---|:---|
| 미래 결제 시각 | 현재 + 1분 이내 | 통과 (서버 간 시계 오차 허용, `ALLOWED_CLOCK_SKEW`) |
| 미래 결제 시각 | 현재 + 1분 초과 | 400 `VALIDATION_ERROR`, Redis에 기록하지 않음 |
| 결제 시각 시간대 | `+00:00`(UTC)로 들어온 결제 | 한국 시각으로 바꿔서 기록 |
| 방 기간 | 종료일 당일 결제 | 기록 |
| 취소 마감 | 종료일 23:59:59 취소 | 취소 성공 |
| 취소 마감 | 종료일 다음 날 00:00:00 취소 | 409 `CHALLENGE_ENDED` |

## 5. 담당 작업 상세

### 5.1 구현 현황

✅ 완료 · ⬜ 미완료

| 번호 | 기능 | 상태 |
|:---:|:---|:---:|
| L1 | 통장 연결 | ✅ |
| L2 | 내 통장 연결 조회 | ✅ |
| L3 | 통장 연결 해제 | ✅ |
| X1 | 결제 승인 수신 | ✅ |
| X2 | 결제 취소 수신 | ✅ |
| F27 | 서버 간 인증 (`X-API-KEY`) | ✅ |

### 5.2 중복 수신 방지 (Redis)

- mock-pay는 응답을 못 받으면 같은 결제를 다시 보냅니다. 같은 `transactionId`가 두 번 기록되지 않도록 Redis에 처리 상태를 남깁니다.
- 키: `payment:approve:{txId}`(X1), `payment:cancel:{txId}`(X2), TTL 10분
  - 승인과 취소는 같은 `transactionId`를 쓰므로 키 앞부분을 나눴습니다. 하나로 쓰면 승인 후 10분 동안 취소가 `DUPLICATE`로 막힙니다.
- 흐름: `SET NX`로 `PROCESSING` 표시 → DB 처리 → 결과 JSON으로 덮어씀
  - 이미 결과가 있으면 첫 응답 내용에 `result`만 `DUPLICATE`로 바꿔 반환
  - 처리 도중 실패하면 표시를 지워 mock-pay의 재시도가 다시 처리되게 함
- 미래 시각 검사는 Redis 표시 **전에** 합니다. 먼저 표시하면 수정해서 다시 보낸 요청도 10분 동안 `DUPLICATE`로 막히기 때문입니다.

### 5.3 DB 커밋 이후 Redis 기록 · Redis 장애 대응

- 문제: 처음에는 한 트랜잭션 안에서 Redis에 결과를 먼저 쓰고 DB를 커밋했습니다. 커밋이 실패하면 DB는 롤백됐는데 Redis에는 `RECORDED`가 남아 재시도가 `DUPLICATE`로 막혔습니다.
- 해결: `PaymentReceiveService`(트랜잭션 없음, Redis)와 `PaymentRecordService`(`@Transactional`, DB)로 클래스를 나눴습니다. `recordService` 호출이 끝난 시점이 커밋 완료 시점이므로, 그 뒤에만 Redis에 결과를 씁니다.
  - 같은 클래스 안에서 호출하면 `@Transactional`이 적용되지 않아 클래스를 분리했습니다.
- Redis 장애: `PaymentReceiptStore`가 Redis 오류(`DataAccessException`)를 로그만 남기고 넘깁니다.
  - 중복 확인을 못 하면 처리를 진행하고, 중복은 `expense.payment_tx_id` UNIQUE 제약이 최종으로 막습니다.
  - 결과 저장에 실패해도 DB는 이미 커밋됐으므로 응답은 정상으로 나갑니다.

### 5.4 서버 간 인증 (F27)

- `/api/external/**` 요청만 검사하고, 사용자 API는 기존 JWT 필터가 담당합니다.
- 키가 맞으면 `ROLE_PAYMENT_SERVER` 권한으로 인증하고, `SecurityConfig`에서 `hasRole("PAYMENT_SERVER")`로 제한합니다.
- 키 비교는 `MessageDigest.isEqual`을 사용합니다. 어느 글자에서 달라지든 비교 시간이 같아 응답 시간 차이로 키를 알아내는 타이밍 공격을 막습니다.
- 필터는 컨트롤러 밖이라 전역 예외 핸들러가 잡지 못하므로, 401 `INVALID_API_KEY` 오류 응답을 필터에서 직접 작성합니다.
- `@Component` 필터가 일반 서블릿 필터로 한 번 더 등록되지 않도록 `PaymentConfig`에서 자동 등록을 껐습니다.

### 5.5 협업 내용

| 상대 파트 | 내용 |
|:---|:---|
| 모의 결제 서버(mock-pay) | X1·X2 요청 형식 맞춤: 결제 시각 필드 `paidAt`(`+09:00` 포함 `OffsetDateTime`), X2 경로 `/{transactionId}/cancel` |
| 지출 집계 | 지출 저장은 `ExpenseService.recordPayment`, 취소는 `ExpenseService.cancelByPaymentTx`에 요청. 제외 카테고리는 지출에 저장하지 않고 집계에서 계산하기로 결정 |
| 방·참여 | 통장 연결 여부 `PaymentLinkService.isLinked` 제공 |
