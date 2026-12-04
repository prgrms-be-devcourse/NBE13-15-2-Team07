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
│   ├── PaymentLinkService           # 1인 1계좌, 재연결, 해제 처리 (L1은 mock-pay에 통장이 있는지 먼저 확인)
│   ├── PaymentReceiveService        # X1·X2 입구: 미래 시각 검사 + Redis 중복 방지 (트랜잭션 없음)
│   ├── PaymentRecordService         # X1·X2 DB 작업 (@Transactional): 통장→사용자→참여→카테고리→지출
│   └── CategoryClassifier           # 업종코드(MCC) → 카테고리
├── client
│   └── MockPayAccountClient         # L1: mock-pay 통장 조회(GET /mock-pay/accounts/{번호})로 실제 있는 통장인지 확인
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
| `MOCK_PAY_BASE_URL` | L1에서 통장이 있는지 물어볼 mock-pay 주소 (선택, 기본값 `http://127.0.0.1:8081`) | `http://127.0.0.1:8081` |

- `application.yaml`의 `payment.api-key`, `payment.mock-pay.base-url`이 이 값을 읽습니다.
- 값이 비어 있으면 서버가 시작될 때 바로 실패합니다. (`PaymentProperties`의 `@NotBlank`, 빈 키로 운영되는 것 방지)

### 2.2 Redis

- X1·X2 중복 수신 방지에 Redis를 사용합니다. (`REDIS_HOST`·`REDIS_PORT`, 기본값 `127.0.0.1:6379`)
- Redis가 꺼져 있어도 결제 수신은 멈추지 않습니다. 중복 확인을 건너뛰고 DB의 `uk_expense_payment_tx_id` UNIQUE 제약이 최종으로 막습니다. (5.4 참고)
- Redis 대기 시간은 명령·연결 모두 1초입니다. Redis가 응답하지 않아도 결제 수신이 오래 멈추지 않게 하기 위해서입니다. (`application.yaml`의 `spring.data.redis.timeout`·`connect-timeout`)

### 2.3 테이블

`schema.sql`의 `payment_link` 테이블을 사용합니다.

| 제약 | 내용 |
|:---|:---|
| `uk_payment_link_user` | 사용자 1명당 통장 1개 |
| `uk_payment_link_fintech` | 같은 핀테크이용번호를 두 사용자가 연결할 수 없음 |
| `fk_payment_link_user` | 사용자 행이 실제로 삭제되면 연결 정보도 삭제 (`ON DELETE CASCADE`) |

해제는 행을 지우지 않고 `status`를 `REVOKED`로 바꾸고 핀테크이용번호를 비우며(NULL), 다시 연결하면 같은 행을 `ACTIVE`로 되살립니다.
회원 탈퇴는 soft delete라서 행이 지워지지 않습니다. 대신 탈퇴할 때 `UserService`가 연결을 해제(`REVOKED`)해서, 재가입한 뒤 같은 통장을 다시 연결할 수 있습니다.
진행 중인 챌린지가 있을 때 해제하면 그 참여에 `ranking_excluded`를 표시합니다. 다시 연결해도 표시는 남아, 그 챌린지 순위·보상에서 제외됩니다.

X1은 업종코드로 구한 카테고리 코드를 `category` 테이블에서 찾으므로, 해당 코드가 테이블에 있어야 합니다. 데이터는 서버가 시작될 때 `InitCategoryDataRunner`가 없는 코드만 넣습니다 (UTILITY, RENT, TELECOM, TRANSPORT, FOOD, CAFE, SHOPPING, LIVING, ETC). 코드가 없으면 X1은 404 `CATEGORY_NOT_FOUND`로 응답하고, mock-pay는 그 결제를 실패(`FAILED`)로 처리합니다.

## 3. API

### 3.1 통장 연결 (로그인 사용자, JWT)

| 번호 | 메서드 · 경로 | 정상 응답 | 오류 |
|:---:|:---|:---|:---|
| L1 | `POST /api/payment-links` | 201, 연결 정보 | 400 `VALIDATION_ERROR` (숫자 24자리 아님)<br>404 `FINTECH_ACCOUNT_NOT_FOUND` (mock-pay에 없는 통장 번호)<br>409 `ALREADY_LINKED` (이미 연결된 통장 있음)<br>409 `FINTECH_NUM_IN_USE` (다른 사용자가 연결한 번호)<br>503 `PAYMENT_PROVIDER_UNAVAILABLE` (mock-pay에 연결할 수 없어 확인 못 함) |
| L2 | `GET /api/payment-links/me` | 200, 연결 정보 | 404 `PAYMENT_LINK_NOT_FOUND` |
| L3 | `DELETE /api/payment-links/me` | 204 (진행 중 챌린지가 있으면 순위 제외 표시) | 404 `PAYMENT_LINK_NOT_FOUND` |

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
| 같은 `transactionId` 재수신 | 200 | `DUPLICATE` (첫 응답과 같은 내용. 첫 요청이 아직 처리 중이면 `transactionId`·`result`만 채워짐) |
| 연결되지 않은 통장 | 200 | `IGNORED_NOT_LINKED` |
| 진행 중 챌린지 없음 / 방 기간 밖 결제 | 200 | `IGNORED_NO_ACTIVE_CHALLENGE` |
| 결제 시각이 미래 | 400 | `VALIDATION_ERROR` |
| 정상 취소 | 200 | `CANCELED` |
| 기록된 적 없는 거래의 취소 (승인 때 무시된 결제, 망취소) | 200 | `NOT_RECORDED` |
| 종료일 이전이지만 방이 진행 중이 아님 | 200 | `IGNORED_ALREADY_SETTLED` |
| 종료일 24:00 이후 취소 | 409 | `CHALLENGE_ENDED` |
| API 키 없음 · 틀림 | 401 | `INVALID_API_KEY` |

무시하는 결제도 200으로 응답하는 이유: mock-pay는 4xx·5xx를 받으면 결제를 실패(`FAILED`)로 처리합니다. 우리 쪽에서 기록할 필요만 없는 결제는 정상 응답으로 끝내야 결제 자체는 승인됩니다.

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
- `ExternalPaymentIntegrationTest`, `PaymentLinkControllerTest`, `PaymentLinkConnectionTest`, `PaymentLinkRaceTest`는 `@SpringBootTest`로 로컬 MySQL·Redis를 사용합니다. `ExternalPaymentIntegrationTest`, `PaymentLinkControllerTest`는 DB를 테스트마다 롤백하고, Redis는 테스트가 쓴 키를 지웁니다. `PaymentLinkConnectionTest`, `PaymentLinkRaceTest`는 실제 커밋이 필요해 롤백하지 않고 테스트가 만든 행을 직접 지웁니다.
- mock-pay 통장 조회는 테스트 안에서 띄우는 가짜 HTTP 서버(`HttpServer`)로 대신하므로, 실제 mock-pay 없이 실행됩니다.

| 테스트 | 종류 | 개수 | 확인 내용 |
|:---|:---|:---:|:---|
| `PaymentLinkServiceTest` | 단위 | 22 | L1~L3: 첫 연결, 409 `ALREADY_LINKED`·`FINTECH_NUM_IN_USE`, mock-pay에 없는 번호 404·확인 불가 503, 저장 중 UNIQUE 위반을 409로 변환, 해제 후 재연결 시 기존 행 재사용, 404 `PAYMENT_LINK_NOT_FOUND`, `isLinked` |
| `PaymentLinkControllerTest` | 통합 | 10 | L1~L3 HTTP 흐름: 201 / 409 / 404(mock-pay에 없는 번호) / 503(확인 불가) / 400(24자리 아님) / 200 / 204 후 404 / 해제 후 재연결 201 / 다른 사용자가 해제한 번호 연결 201 |
| `MockPayAccountClientTest` | 단위 | 5 | mock-pay 응답 200 → 있음, 404 → 없음, 5xx·연결 실패 → 503, 통장 조회 경로 |
| `PaymentLinkConnectionTest` | 통합 | 1 | L1이 mock-pay 응답을 기다리는 동안 DB 커넥션을 잡고 있지 않음 |
| `PaymentLinkRaceTest` | 통합 | 2 (각 5회 반복) | 동시 L1 요청: 같은 번호를 두 사용자가 → 1명만 성공, 나머지 409 `FINTECH_NUM_IN_USE` / 같은 사용자가 두 번 → 1번만 성공, 나머지 409 `ALREADY_LINKED` |
| `PaymentReceiveServiceTest` | 단위 | 21 | X1·X2 분기 전체, 커밋 실패 시 Redis 결과 미저장, 시각 경계값 (4.2 참고) |
| `PaymentReceiptStoreTest` | 단위 | 15 | Redis 키 분리(승인/취소), TTL 10분, 결과 저장·복원, Redis 장애 시 예외 없음 |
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

> **명세와 다른 점:** 명세는 "결제 시각이 미래면 400"이지만, mock-pay와 우리 서버의 시계가 조금만 어긋나도 정상 결제가 막히지 않도록 1분까지 허용합니다 (`PaymentReceiveService.ALLOWED_CLOCK_SKEW`). 명세대로 오차를 허용하지 않으려면 이 값을 `Duration.ZERO`로 바꾸면 됩니다.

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

### 5.2 통장 연결(L1): mock-pay 확인과 동시 요청

- 연결 전에 mock-pay 통장 조회(`GET /mock-pay/accounts/{번호}`)로 실제 있는 통장인지 확인합니다. 없으면 404 `FINTECH_ACCOUNT_NOT_FOUND`, 연결 실패·타임아웃(연결 2초, 응답 3초)·5xx면 503 `PAYMENT_PROVIDER_UNAVAILABLE`입니다.
- mock-pay를 기다리는 동안 DB 커넥션을 잡지 않도록 L1을 세 단계로 나눴습니다. 그래서 `link()`에는 `@Transactional`을 붙이지 않습니다.
  1. 빠른 검사 (DB 조회만): 이미 연결됨·다른 사람 번호면 mock-pay를 부르지 않고 409
  2. mock-pay 확인 (트랜잭션 밖)
  3. 쓰기 트랜잭션 (`TransactionOperations`): 2를 기다리는 사이 상태가 바뀌었을 수 있어 검사를 다시 하고 저장
- 동시에 들어온 요청이 3의 재검사를 함께 통과하면 DB UNIQUE 제약(`uk_payment_link_user`, `uk_payment_link_fintech`)에 걸립니다. 이때 500 대신 먼저 커밋된 쪽 상태를 다시 보고 409 `ALREADY_LINKED`·`FINTECH_NUM_IN_USE`로 응답합니다.

### 5.3 중복 수신 방지 (Redis)

- 같은 결제가 다시 들어올 수 있습니다 (수동 재전송, 네트워크 중복 등). 같은 `transactionId`가 두 번 기록되지 않도록 Redis에 처리 상태를 남깁니다.
- mock-pay는 X1을 재시도하지 않습니다. 응답이 5초 안에 오지 않으면 X2 망취소를 한 번 보냅니다. X1이 이미 기록됐으면 `CANCELED`, 기록되지 않았으면 `NOT_RECORDED`로 응답합니다.
- 키: `payment:approve:{txId}`(X1), `payment:cancel:{txId}`(X2), TTL 10분
  - 승인과 취소는 같은 `transactionId`를 쓰므로 키 앞부분을 나눴습니다. 하나로 쓰면 승인 후 10분 동안 취소가 `DUPLICATE`로 막힙니다.
- 흐름: `SET NX`로 `PROCESSING` 표시 → DB 처리 → 결과 JSON으로 덮어씀
  - 이미 결과가 있으면 첫 응답 내용에 `result`만 `DUPLICATE`로 바꿔 반환
  - 처리 도중 실패하면 표시를 지워, 같은 결제를 다시 보냈을 때 처리되게 함
- 미래 시각 검사는 Redis 표시 **전에** 합니다. 먼저 표시하면 수정해서 다시 보낸 요청도 10분 동안 `DUPLICATE`로 막히기 때문입니다.

### 5.4 DB 커밋 이후 Redis 기록 · Redis 장애 대응

- 문제: 처음에는 한 트랜잭션 안에서 Redis에 결과를 먼저 쓰고 DB를 커밋했습니다. 커밋이 실패하면 DB는 롤백됐는데 Redis에는 `RECORDED`가 남아, 같은 결제를 다시 보내도 `DUPLICATE`로 막혔습니다.
- 해결: `PaymentReceiveService`(트랜잭션 없음, Redis)와 `PaymentRecordService`(`@Transactional`, DB)로 클래스를 나눴습니다. `recordService` 호출이 끝난 시점이 커밋 완료 시점이므로, 그 뒤에만 Redis에 결과를 씁니다.
  - 같은 클래스 안에서 호출하면 `@Transactional`이 적용되지 않아 클래스를 분리했습니다.
- Redis 장애: `PaymentReceiptStore`가 Redis 오류(`DataAccessException`)를 로그만 남기고 넘깁니다.
  - 중복 확인을 못 하면 처리를 진행하고, 중복은 `expense.payment_tx_id` UNIQUE 제약이 최종으로 막습니다.
  - 결과 저장에 실패해도 DB는 이미 커밋됐으므로 응답은 정상으로 나갑니다.
  - Redis 명령·연결 대기 시간을 1초로 줄였습니다 (`spring.data.redis.timeout`, `connect-timeout`). 기본값(명령 60초, 연결 10초)이면 Redis 장애 때 X1 응답이 mock-pay의 응답 대기 시간(5초)을 넘겨, 타임아웃으로 결제가 실패하고 망취소가 일어나기 때문입니다.

### 5.5 서버 간 인증 (F27)

- `/api/external/**` 요청만 검사하고, 사용자 API는 기존 JWT 필터가 담당합니다.
- 키가 맞으면 `ROLE_PAYMENT_SERVER` 권한으로 인증하고, `SecurityConfig`에서 `hasRole("PAYMENT_SERVER")`로 제한합니다.
- 키 비교는 `MessageDigest.isEqual`을 사용합니다. 어느 글자에서 달라지든 비교 시간이 같아 응답 시간 차이로 키를 알아내는 타이밍 공격을 막습니다.
- 필터는 컨트롤러 밖이라 전역 예외 핸들러가 잡지 못하므로, 401 `INVALID_API_KEY` 오류 응답을 필터에서 직접 작성합니다.
- `@Component` 필터가 일반 서블릿 필터로 한 번 더 등록되지 않도록 `PaymentConfig`에서 자동 등록을 껐습니다.

### 5.6 협업 내용

| 상대 파트 | 내용 |
|:---|:---|
| 모의 결제 서버(mock-pay) | X1·X2 요청 형식 맞춤: 결제 시각 필드 `paidAt`(`+09:00` 포함 `OffsetDateTime`), X2 경로 `/{transactionId}/cancel`<br>L1에서 mock-pay 통장 조회(M8)로 실제 있는 통장인지 확인 (`MockPayAccountClient`) |
| 지출 집계 | 지출 저장은 `ExpenseService.recordPayment`, 취소는 `ExpenseService.cancelByPaymentTx`에 요청. 제외 카테고리는 지출에 저장하지 않고 집계에서 계산하기로 결정 |
| 카테고리 | `CategoryClassifier`가 MCC로 구한 코드를 `category` 테이블에서 조회 (데이터는 `InitCategoryDataRunner`가 서버 시작 시 넣음) |
| 방·참여 | 통장 연결 여부 `PaymentLinkService.isLinked` 제공 → `RoomService`가 방 생성·참여 시 확인 (연결 안 됨 409 `PAYMENT_LINK_REQUIRED`) |
| 챌린지 결과 | L3 해제 시 `ParticipationService.markRankingExcludedIfInProgress`로 진행 중 참여에 순위 제외 표시. `ResultService`가 정산 시 이 표시나 `isLinked`로 확인해 랭킹에서 제외 (`ExcludedReason.UNLINKED`) |
| 회원 | `UserService`가 회원 탈퇴 시 `isLinked` 확인 후 `unlink`로 연결 해제 |
