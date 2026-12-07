# NBE13-15-2-Team07

2026년 프로그래머스 2차 프로젝트 07팀

## 파트별 문서

| 파트 | 내용 |
|:---|:---|
| [인증 · 회원 · 공통(global)](docs/README-auth.md) | 카카오 로그인, 토큰 재발급·로그아웃, 내 정보, 회원 탈퇴, 공통 설정 |
| [결제 연동(payment)](#결제-연동-파트-payment) | 통장 연결(L1~L3), 결제 승인·취소 수신(X1·X2), Redis 중복 방지, 서버 간 인증 |
| [방(room)](#방--참여-room) | 방 만들기·조회·참여·취소 API, 시작일 스케줄러, Redis 락·캐시 |
| [참여 · 지출 · 결과 · 보상](#참여--지출--결과--보상) | 지출 집계, 챌린지 정산, 순위·통계·티어 점수 |
| [티어](#티어-파트-tier) | 티어 규칙, 조회 API, 점수 반영 검증, 웹 경로 정리, 시드 |
| [트랜잭션 · 통장 연결 검증](#트랜잭션--통장-연결-검증-파트-transactional) | Mock_Pay 통장 확인(M8), `link()` 3단계 트랜잭션, 동시 요청 409, 후속 제안 |

## 연동 테스트 (웹 + Mock_Pay)

- 순서와 설정은 `MOCKPAY_TEST_NOTES.md`를 따릅니다.
- `seed.sql`은 진행 중인 방 `mockpay-test`와 더미 사용자 dummyA, dummyB(통장 연결 포함)를 만듭니다. 정산이 끝난 방 위에서도 다시 실행할 수 있습니다.
- **Mock_Pay와 팀 서버를 함께 올려야 합니다.** 통장 연결은 Mock_Pay의 통장 조회 API(M8)에 의존합니다.

---

## 결제 연동 파트 (payment)

---

### 1. 파트 소개
- 사용자의 통장을 서비스에 연결하고, 모의 결제 서버(mock-pay)가 보내는 결제 승인·취소를 받아 챌린지 지출로 기록하는 기능입니다.
- 통장 연결 API 3개(L1~L3)와 결제 서버 수신 API 2개(X1·X2), 서버 간 인증(F27)을 구현했습니다.

#### 사용 기술
- Spring Web MVC, Spring Data JPA, Validation
- Spring Security (서버 간 인증 필터 `ApiKeyAuthFilter`)
- Spring Data Redis (결제 중복 수신 방지)
- JUnit 5, Mockito, MockMvc

#### 패키지 구조 요약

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

### 2. 실행 시 필요한 설정

#### 2.1 환경 변수

| 변수 | 설명 | 예시 값 |
|:---|:---|:---|
| `PAYMENT_API_KEY` | mock-pay가 X1·X2 호출 시 `X-API-KEY` 헤더로 보내는 키. mock-pay 쪽 설정과 같아야 함 | `your_payment_api_key` |
| `MOCK_PAY_BASE_URL` | L1에서 통장이 있는지 물어볼 mock-pay 주소 (선택, 기본값 `http://127.0.0.1:8081`) | `http://127.0.0.1:8081` |

- `application.yaml`의 `payment.api-key`, `payment.mock-pay.base-url`이 이 값을 읽습니다.
- 값이 비어 있으면 서버가 시작될 때 바로 실패합니다. (`PaymentProperties`의 `@NotBlank`, 빈 키로 운영되는 것 방지)

#### 2.2 Redis

- X1·X2 중복 수신 방지에 Redis를 사용합니다. (`REDIS_HOST`·`REDIS_PORT`, 기본값 `127.0.0.1:6379`)
- Redis가 꺼져 있어도 결제 수신은 멈추지 않습니다. 중복 확인을 건너뛰고 DB의 `uk_expense_payment_tx_id` UNIQUE 제약이 최종으로 막습니다. (5.4 참고)
- Redis 대기 시간은 명령·연결 모두 1초입니다. Redis가 응답하지 않아도 결제 수신이 오래 멈추지 않게 하기 위해서입니다. (`application.yaml`의 `spring.data.redis.timeout`·`connect-timeout`)

#### 2.3 테이블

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

### 3. API

#### 3.1 통장 연결 (로그인 사용자, JWT)

| 번호 | 메서드 · 경로 | 정상 응답 | 오류 |
|:---:|:---|:---|:---|
| L1 | `POST /api/payment-links` | 201, 연결 정보 | 400 `VALIDATION_ERROR` (숫자 24자리 아님)<br>404 `FINTECH_ACCOUNT_NOT_FOUND` (mock-pay에 없는 통장 번호)<br>409 `ALREADY_LINKED` (이미 연결된 통장 있음)<br>409 `FINTECH_NUM_IN_USE` (다른 사용자가 연결한 번호)<br>503 `PAYMENT_PROVIDER_UNAVAILABLE` (mock-pay에 연결할 수 없어 확인 못 함) |
| L2 | `GET /api/payment-links/me` | 200, 연결 정보 | 404 `PAYMENT_LINK_NOT_FOUND` |
| L3 | `DELETE /api/payment-links/me` | 204 (진행 중 챌린지가 있으면 순위 제외 표시) | 404 `PAYMENT_LINK_NOT_FOUND` |

요청 본문(L1): `{"fintechUseNum": "123456789012345678901234"}`<br>
응답: `linkId`, `fintechUseNum`, `status`, `linkedAt`

#### 3.2 결제 수신 (mock-pay → 우리 서버, `X-API-KEY`)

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

#### 3.3 업종코드(MCC) → 카테고리

| MCC | 카테고리 | MCC | 카테고리 |
|:---:|:---|:---:|:---|
| 1111 | UTILITY | 5812 | FOOD |
| 2222 | RENT | 5814 | CAFE |
| 3333 | TELECOM | 5311 | SHOPPING |
| 4444 | TRANSPORT | 5411 | LIVING |
| 그 외 | ETC | | |

### 4. 검증

#### 4.1 테스트 실행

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

#### 4.2 시각 경계값 확인 방법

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

### 5. 담당 작업 상세

#### 5.1 구현 현황

✅ 완료 · ⬜ 미완료

| 번호 | 기능 | 상태 |
|:---:|:---|:---:|
| L1 | 통장 연결 | ✅ |
| L2 | 내 통장 연결 조회 | ✅ |
| L3 | 통장 연결 해제 | ✅ |
| X1 | 결제 승인 수신 | ✅ |
| X2 | 결제 취소 수신 | ✅ |
| F27 | 서버 간 인증 (`X-API-KEY`) | ✅ |

#### 5.2 통장 연결(L1): mock-pay 확인과 동시 요청

- 연결 전에 mock-pay 통장 조회(`GET /mock-pay/accounts/{번호}`)로 실제 있는 통장인지 확인합니다. 없으면 404 `FINTECH_ACCOUNT_NOT_FOUND`, 연결 실패·타임아웃(연결 2초, 응답 3초)·5xx면 503 `PAYMENT_PROVIDER_UNAVAILABLE`입니다.
- mock-pay를 기다리는 동안 DB 커넥션을 잡지 않도록 L1을 세 단계로 나눴습니다. 그래서 `link()`에는 `@Transactional`을 붙이지 않습니다.
  1. 빠른 검사 (DB 조회만): 이미 연결됨·다른 사람 번호면 mock-pay를 부르지 않고 409
  2. mock-pay 확인 (트랜잭션 밖)
  3. 쓰기 트랜잭션 (`TransactionOperations`): 2를 기다리는 사이 상태가 바뀌었을 수 있어 검사를 다시 하고 저장
- 동시에 들어온 요청이 3의 재검사를 함께 통과하면 DB UNIQUE 제약(`uk_payment_link_user`, `uk_payment_link_fintech`)에 걸립니다. 이때 500 대신 먼저 커밋된 쪽 상태를 다시 보고 409 `ALREADY_LINKED`·`FINTECH_NUM_IN_USE`로 응답합니다.

#### 5.3 중복 수신 방지 (Redis)

- 같은 결제가 다시 들어올 수 있습니다 (수동 재전송, 네트워크 중복 등). 같은 `transactionId`가 두 번 기록되지 않도록 Redis에 처리 상태를 남깁니다.
- mock-pay는 X1을 재시도하지 않습니다. 응답이 5초 안에 오지 않으면 X2 망취소를 한 번 보냅니다. X1이 이미 기록됐으면 `CANCELED`, 기록되지 않았으면 `NOT_RECORDED`로 응답합니다.
- 키: `payment:approve:{txId}`(X1), `payment:cancel:{txId}`(X2), TTL 10분
  - 승인과 취소는 같은 `transactionId`를 쓰므로 키 앞부분을 나눴습니다. 하나로 쓰면 승인 후 10분 동안 취소가 `DUPLICATE`로 막힙니다.
- 흐름: `SET NX`로 `PROCESSING` 표시 → DB 처리 → 결과 JSON으로 덮어씀
  - 이미 결과가 있으면 첫 응답 내용에 `result`만 `DUPLICATE`로 바꿔 반환
  - 처리 도중 실패하면 표시를 지워, 같은 결제를 다시 보냈을 때 처리되게 함
- 미래 시각 검사는 Redis 표시 **전에** 합니다. 먼저 표시하면 수정해서 다시 보낸 요청도 10분 동안 `DUPLICATE`로 막히기 때문입니다.

#### 5.4 DB 커밋 이후 Redis 기록 · Redis 장애 대응

- 문제: 처음에는 한 트랜잭션 안에서 Redis에 결과를 먼저 쓰고 DB를 커밋했습니다. 커밋이 실패하면 DB는 롤백됐는데 Redis에는 `RECORDED`가 남아, 같은 결제를 다시 보내도 `DUPLICATE`로 막혔습니다.
- 해결: `PaymentReceiveService`(트랜잭션 없음, Redis)와 `PaymentRecordService`(`@Transactional`, DB)로 클래스를 나눴습니다. `recordService` 호출이 끝난 시점이 커밋 완료 시점이므로, 그 뒤에만 Redis에 결과를 씁니다.
  - 같은 클래스 안에서 호출하면 `@Transactional`이 적용되지 않아 클래스를 분리했습니다.
- Redis 장애: `PaymentReceiptStore`가 Redis 오류(`DataAccessException`)를 로그만 남기고 넘깁니다.
  - 중복 확인을 못 하면 처리를 진행하고, 중복은 `expense.payment_tx_id` UNIQUE 제약이 최종으로 막습니다.
  - 결과 저장에 실패해도 DB는 이미 커밋됐으므로 응답은 정상으로 나갑니다.
  - Redis 명령·연결 대기 시간을 1초로 줄였습니다 (`spring.data.redis.timeout`, `connect-timeout`). 기본값(명령 60초, 연결 10초)이면 Redis 장애 때 X1 응답이 mock-pay의 응답 대기 시간(5초)을 넘겨, 타임아웃으로 결제가 실패하고 망취소가 일어나기 때문입니다.

#### 5.5 서버 간 인증 (F27)

- `/api/external/**` 요청만 검사하고, 사용자 API는 기존 JWT 필터가 담당합니다.
- 키가 맞으면 `ROLE_PAYMENT_SERVER` 권한으로 인증하고, `SecurityConfig`에서 `hasRole("PAYMENT_SERVER")`로 제한합니다.
- 키 비교는 `MessageDigest.isEqual`을 사용합니다. 어느 글자에서 달라지든 비교 시간이 같아 응답 시간 차이로 키를 알아내는 타이밍 공격을 막습니다.
- 필터는 컨트롤러 밖이라 전역 예외 핸들러가 잡지 못하므로, 401 `INVALID_API_KEY` 오류 응답을 필터에서 직접 작성합니다.
- `@Component` 필터가 일반 서블릿 필터로 한 번 더 등록되지 않도록 `PaymentConfig`에서 자동 등록을 껐습니다.

#### 5.6 협업 내용

| 상대 파트 | 내용 |
|:---|:---|
| 모의 결제 서버(mock-pay) | X1·X2 요청 형식 맞춤: 결제 시각 필드 `paidAt`(`+09:00` 포함 `OffsetDateTime`), X2 경로 `/{transactionId}/cancel`<br>L1에서 mock-pay 통장 조회(M8)로 실제 있는 통장인지 확인 (`MockPayAccountClient`) |
| 지출 집계 | 지출 저장은 `ExpenseService.recordPayment`, 취소는 `ExpenseService.cancelByPaymentTx`에 요청. 제외 카테고리는 지출에 저장하지 않고 집계에서 계산하기로 결정 |
| 카테고리 | `CategoryClassifier`가 MCC로 구한 코드를 `category` 테이블에서 조회 (데이터는 `InitCategoryDataRunner`가 서버 시작 시 넣음) |
| 방·참여 | 통장 연결 여부 `PaymentLinkService.isLinked` 제공 → `RoomService`가 방 생성·참여 시 확인 (연결 안 됨 409 `PAYMENT_LINK_REQUIRED`) |
| 챌린지 결과 | L3 해제 시 `ParticipationService.markRankingExcludedIfInProgress`로 진행 중 참여에 순위 제외 표시. `ResultService`가 정산 시 이 표시나 `isLinked`로 확인해 랭킹에서 제외 (`ExcludedReason.UNLINKED`) |
| 회원 | `UserService`가 회원 탈퇴 시 `isLinked` 확인 후 `unlink`로 연결 해제 |

---

## 방 · 참여 (room)

> 방 담당 파트 README
> 방 만들기·조회·참여·취소 API 7개, 시작일 스케줄러, 방 참여 Redis 락, 방 만들기 선택지 캐시

---

### 1. 담당 범위

| ID | 메서드 · 경로 | 설명 | 권한 | 성공 |
|---|---|---|---|---|
| R1 | `GET /api/rooms/options` | 방 만들기 선택지 (기간·상한선, 제외 가능 카테고리, 시작일 범위) | 공개 | 200 |
| R2 | `POST /api/rooms` | 방 만들기 (만든 사람이 첫 참여자) | USER | 201 |
| R3 | `GET /api/rooms?periodType=&budgetLimit=` | 모집 중인 공개 방 목록 (Slice) | 공개 | 200 |
| R4 | `GET /api/rooms/{roomId}` | 방 상세 (비공개 방은 멤버만) | 공개·멤버 | 200 |
| R6 | `POST /api/rooms/participants` | 방 참여 (`roomId` 또는 `inviteCode` 중 정확히 하나) | USER | 201 |
| R7 | `DELETE /api/rooms/{roomId}/participants/me` | 시작 전 참여 취소 | 멤버 | 204 |
| R8 | `GET /api/rooms/{roomId}/participants` | 참여자 목록 (참여 순) | 멤버 | 200 |

- **시작일 스케줄러**: 매일 00:00(서울)에 시작일이 된 모집 중인 방을 시작하거나 닫습니다.
- `GET /api/rooms/{roomId}/ranking`(S2)은 같은 컨트롤러에 있지만 결과 파트 담당입니다.

---

### 2. 파일 구조

```
com.kdt.nbe13152team07.room
├── controller   RoomController           R1·R2·R3·R4·R6·R7·R8
├── facade       RoomLockFacade           R2·R6·R7 앞에서 Redis 락만 담당 (@Transactional 없음)
├── service      RoomService              방 비즈니스 규칙 (@Transactional)
├── scheduler    RoomScheduler            시작일 스케줄러 (00:00)
├── cache        RoomOptionsCache         R1 고정 선택지 캐시 (@Cacheable), RoomStaticOptions
├── policy       PeriodType               기간별 일수·상한선
│                StartDatePolicy          시작일 범위 (내일 ~ 14일 뒤)
│                InviteCodeGenerator      초대 코드 8자리 (SecureRandom)
├── entity       Room, RoomStatus, Visibility
├── repository   RoomRepository, ParticipationRepository (참여 저장소, 팀 공용)
└── dto          RoomCreateRequest, RoomCreatedResponse, RoomDetailResponse, RoomJoinRequest,
                 RoomSummaryResponse, RoomOptionsResponse, MemberResponse
```

> 실제 패키지는 `room` 하나이고, 위의 분류는 역할 설명용입니다. 참여 엔티티(`Participation`)와 응답(`ParticipationResponse`)은 `Participation` 패키지에 있습니다.

---

### 3. 방 규칙

#### 기간 · 상한선 (`PeriodType`)

| 기간 | 일수 | 상한선 (원) |
|---|---|---|
| `WEEK1` | 7 | 50,000 / 100,000 / 150,000 / 200,000 |
| `WEEK2` | 14 | 100,000 / 200,000 / 300,000 / 400,000 |
| `WEEK4` | 28 | 400,000 / 600,000 / 800,000 / 1,000,000 |

- 종료일 = 시작일 + 일수 - 1 (서버가 계산)
- 시작일은 **내일 ~ 14일 뒤** (`StartDatePolicy`, `Clock` 기준)
- 정원 2~50명, 제외 카테고리 0~4개 (`excludable = true`인 카테고리만)

#### 방 상태

```
RECRUITING ──(시작일 00:00, 2명 이상)──▶ IN_PROGRESS ──(종료)──▶ SETTLING ──▶ SETTLED
    │                                        │                  (결과 파트)
    └──(시작일 2명 미만 / R7로 0명)──▶ DELETED ◀──(P2 포기 후 2명 미만, 참여 파트)
```

- 상태는 setter가 아니라 `Room`의 상태 메서드(`start()`, `delete()`)로만 바꿉니다. 허용되지 않은 전이는 `IllegalStateException`
- `DELETED`는 행을 지우지 않는 **소프트 삭제**입니다.

#### 초대 코드
- 비공개 방만 발급, 공개 방은 `null`
- 영문 대문자·숫자 8자리 (`SecureRandom`), `room.invite_code`는 `utf8mb4_bin` + `UNIQUE` + `CHECK '^[A-Z0-9]{8}$'`
- R4에서는 그 방 멤버에게만 보입니다.

---

### 4. API별 검사 순서

명세의 오류 우선순위 **401 → 400 → 404 → 403 → 409**를 따르고, 모든 검사가 저장보다 먼저라 **거절한 요청은 데이터를 바꾸지 않습니다.**

#### R2 방 만들기

| 순서 | 검사 | 오류 |
|---|---|---|
| 400 | `@Valid` 형식 → 제목(공백 제거 후 1~30자) → 기간별 상한선 → 시작일 범위 → 제외 카테고리(중복·존재·`excludable`) | `VALIDATION_ERROR` |
| 404 | 회원 | `USER_NOT_FOUND` |
| 409 | 통장 연결 → 이미 참여 중 → 재참여 제한 | `PAYMENT_LINK_REQUIRED` / `ALREADY_PARTICIPATING` / `REJOIN_NOT_ALLOWED_YET` |
| 저장 | 방(`RECRUITING`) + 만든 사람의 참여(`ACTIVE`) | — |

#### R6 방 참여

| 순서 | 검사 | 오류 |
|---|---|---|
| 400 | `roomId`·`inviteCode` 중 정확히 하나 / 초대 코드 형식(`[A-Z0-9]{8}`) | `VALIDATION_ERROR` |
| 404 | 방(`roomId`) / 초대 코드로 방 / 회원 | `ROOM_NOT_FOUND` / `INVALID_INVITE_CODE` / `USER_NOT_FOUND` |
| 403 | 비공개 방인데 `roomId`로 참여 | `INVITE_CODE_REQUIRED` |
| 409 | 통장 → 모집 중(상태 `RECRUITING` **그리고** 오늘 < 시작일) → 이미 참여 중 → 재참여 제한 → 정원 | `PAYMENT_LINK_REQUIRED` / `ROOM_NOT_RECRUITING` / `ALREADY_PARTICIPATING` / `REJOIN_NOT_ALLOWED_YET` / `ROOM_FULL` |

- 상태와 날짜를 **둘 다** 보는 이유: 스케줄러가 00:00에 상태를 바꾸기 전이나 실패한 경우에도 시작한 방에 들어가지 않게 하려고

#### R7 시작 전 참여 취소

| 순서 | 동작 | 오류 |
|---|---|---|
| 1 | 방 확인 | 404 `ROOM_NOT_FOUND` |
| 2 | 내 `ACTIVE` 참여 확인 | 403 `NOT_ROOM_MEMBER` |
| 3 | 시작 전인지 (상태 + 날짜) | 409 `ROOM_NOT_RECRUITING` |
| 4 | 참여 행 삭제 (**하드 삭제**) | — |
| 5 | `User.restrictRejoin(today)` → 다음 날부터 참여·방 만들기 가능 | — |
| 6 | 남은 `ACTIVE` 참여자가 0명이면 `room.delete()` → `DELETED` | — |

- 6번의 `count`는 JPQL이라 Hibernate가 실행 직전에 **flush**해서 4번의 DELETE가 먼저 반영됩니다.

#### R4 · R8
- R4: 비공개 방은 멤버만 조회 (아니면 403 `NOT_ROOM_MEMBER`), 비로그인도 공개 방은 조회 가능
- R8: 로그인 + 멤버만, `@EntityGraph(attributePaths = "user")`로 회원을 함께 조회해 N+1 방지

#### 만든 사람 (`creator`, `isCreator`, `creatorNickname`)
- `room` 테이블에 만든 사람 컬럼이 없어서, **그 방에 가장 먼저 참여한 사람**(`participation.id`가 가장 작은 행)을 만든 사람으로 봅니다. R2에서 방과 만든 사람의 참여를 함께 저장하므로 첫 참여자가 만든 사람입니다.
- R4: `findFirstByRoomIdOrderByIdAsc`로 만든 사람을 찾아 `creator { userId, nickname }`, 로그인한 본인이면 `isCreator = true` (비로그인도 만든 사람은 보임)
- R8: 참여자마다 `isCreator` 표시
- R3: 방마다 조회하지 않고, 페이지의 방 id들로 **한 번에** 조회 (`findCreatorParticipations`: 방별 `min(participation.id)` 서브쿼리 + `join fetch user`) → `Map<방 id, 닉네임>`

#### 멤버 · 인원 판단 (정산 이후 포함)
| 방 상태 | 멤버 판단 (R4·R8 접근) | 인원 · 목록 (R4 `memberCount`, R8) |
|---|---|---|
| `RECRUITING`, `IN_PROGRESS` | 그 방에 **참여 기록이 있으면** 멤버 (`existsByRoomIdAndUserId`) | `ACTIVE`만 |
| `SETTLING`, `SETTLED` | 같음 | `ACTIVE` + `COMPLETED` + `GIVEN_UP` (끝까지 한 사람 + 포기한 사람) |

- 이유: 정산이 끝나면 참여 상태가 `ACTIVE` → `COMPLETED`로 바뀌어서, `ACTIVE`만 멤버로 보면 **자기가 참여했던 비공개 방을 못 보고 인원도 0명**이 되기 때문입니다.
- R7로 취소한 사람은 참여 행이 지워지므로 멤버가 아닙니다.

---

### 5. 시작일 스케줄러

```
RoomScheduler.startRoomsAtMidnight()   @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Seoul")
 ├ roomService.findRoomIdsToStart(today)      시작일 ≤ 오늘인 RECRUITING 방의 id만 (readOnly)
 └ for 방마다
      try   roomService.startRoom(roomId, today)   ← 방마다 @Transactional
      catch log.error("시작일 처리 실패 roomId={}", ...)  → 다음 방 계속
```

| 남은 참여자 | 처리 |
|---|---|
| 2명 이상 | `room.start()` → `IN_PROGRESS` |
| 2명 미만 | `room.delete()` → `DELETED`, 남은 참여자 `ROOM_CANCELED` (재참여 제한 없음) |

- **방마다 트랜잭션**: 한 방의 예외로 이미 처리한 방까지 롤백되지 않게, 커넥션을 오래 붙잡지 않게
- **try/catch**: 예외가 반복문 밖으로 나가 뒤의 방들이 처리되지 않는 것(poison item)을 막음
- **"시작일 ≤ 오늘"**: 서버가 꺼져 하루를 건너뛰어도 다음 실행에서 밀린 방까지 처리
- **멱등**: `startRoom`은 방을 다시 조회해 `RECRUITING`이 아니면 그냥 끝나므로 다시 실행해도 결과가 같음
- `@Transactional`은 프록시로 동작하므로, 같은 클래스 안 `this` 호출이 되지 않게 스케줄러와 서비스를 나눴습니다.

---

### 6. Redis

#### 6.1 방 참여 락 (`RoomLockFacade` → 공통 `RedisLockManager`)

| API | 락 키 (순서대로) | 이유 |
|---|---|---|
| R2 | `lock:user:{userId}` | 같은 사람의 중복 요청 (방은 아직 없음) |
| R6 | `lock:room:{roomId}` → `lock:user:{userId}` | 정원을 다투는 방 + 같은 사람. 팀 전체가 같은 순서로 잡아 교착 방지 |
| R7 | `lock:room:{roomId}` | 같은 방의 참여·취소를 한 번에 하나씩 |

- TTL 3초, 락을 못 잡으면 기다리지 않고 409 `REQUEST_IN_PROGRESS`
- 초대 코드로 참여하면 먼저 코드로 방 id를 찾고 같은 키로 잠급니다. 없는 코드는 락 없이 404
- **Facade에는 `@Transactional`을 두지 않습니다.** 붙이면 서비스가 바깥 트랜잭션에 참여해 커밋이 락 해제보다 늦어지고, 그 틈에 다음 요청이 커밋되지 않은 참여를 보지 못해 정원 검사를 통과할 수 있습니다.
- "한 사람당 진행 중 참여 1개"는 DB가 마지막에 막습니다 (`active_user_id` 생성 컬럼 + `UNIQUE`). 정원은 DB 제약으로 표현할 수 없어서 서비스 검사 + 락으로 지킵니다.

#### 6.2 R1 선택지 캐시 (`RoomOptionsCache`)

| 항목 | 값 |
|---|---|
| 캐시 이름 | `CacheNames.ROOM_OPTIONS` → Redis 키 `cache:roomOptions::SimpleKey []` |
| 캐시하는 것 | 기간·상한선, 제외 가능 카테고리 (`RoomStaticOptions`) |
| 캐시하지 않는 것 | 시작일 범위 — 날짜가 바뀌면 달라져서 요청마다 계산 |
| TTL | 1시간 (`spring.cache.redis.time-to-live`) |
| 무효화 | 카테고리 추가·수정·삭제 시 `CategoryService`의 `@CacheEvict(ROOM_OPTIONS)` |

- `@Cacheable`도 프록시로 동작하므로 `RoomService` 안이 아니라 별도 빈에 두었습니다.

---

### 7. 성능 개선: R3 목록 N+1

#### 문제
`rooms.map(room -> toSummary(room))`이 방마다 `toSummary`를 호출하고, 그 안에서 **참여자 수 COUNT · 제외 카테고리 지연 로딩(`@ElementCollection`) · 카테고리 이름 조회**가 방마다 실행됐습니다.
→ 요청 1번당 쿼리 **1 + 방 개수 × 3** (기본 페이지 20개면 61번)

#### 해결

| 반복되던 조회 | 바꾼 방법 |
|---|---|
| 참여자 수 | 방 id를 모아 `countActiveByRoomIds` (`IN` + `GROUP BY`) 1회 → `Map<방 id, 개수>`, 0명은 `getOrDefault(..., 0L)` |
| 제외 카테고리 | `Room.excludedCategoryIds`에 `@BatchSize(size = 50)` → `IN` 쿼리 1회 (size는 최대 페이지 크기 50에 맞춤) |
| 카테고리 이름 | 모든 방의 카테고리 id를 `Set`으로 모아 `findAllById` 1회 → `Map<카테고리 id, 이름>` |

- 컬렉션 fetch join은 페이징을 DB가 아닌 메모리에서 하게 되므로(HHH90003004) 쓰지 않았습니다.
- 이후 만든 사람 닉네임(`creatorNickname`)도 같은 방식(방 id를 모아 한 번에 조회 → Map)으로 추가해서, 현재는 **요청당 5번**(방 개수와 무관)입니다. 아래 측정값은 만든 사람 조회를 넣기 전(4번) 기준입니다.

#### 결과

| 측정 | 개선 전 | 개선 후 |
|---|---|---|
| SQL 로그 (공개 방 5개) | 16번 | **4번** (방 개수와 무관) |
| k6 평균 응답 시간 | 120.28ms | **19.46ms** |
| k6 p95 응답 시간 | 147.48ms | **26.42ms** |
| k6 처리량 | 165.5 req/s | **1,011 req/s** |

- k6 조건: 로컬 PC, 공개 방 50개, R3 첫 페이지(20개), 동시 사용자 20명이 30초 동안 연속 호출, 워밍업 1회 후 측정, SQL 로그 끔
- 로컬 측정이라 절대 수치가 아니라 **같은 조건의 전후 비교**입니다.

---

### 8. 검증

#### 8.1 테스트 실행

```bash
./gradlew test --tests "com.kdt.nbe13152team07.room.*"    # MacOS·Linux
.\gradlew test --tests "com.kdt.nbe13152team07.room.*"    # Windows
```

- Windows에서 `"*room*"`처럼 패키지 이름 없이 `*`만 쓰면, Java 런처가 현재 폴더의 파일 이름으로 바꿔 버려 테스트를 못 찾을 수 있습니다. 패키지 이름으로 지정하세요.
- `RoomLockConcurrencyTest`만 로컬 Redis(`127.0.0.1:6379`)가 필요합니다. Redis가 꺼져 있으면 실패가 아니라 **skipped**로 처리됩니다.

| 테스트 | 종류 | 개수 | 확인 내용 |
|---|---|:---:|---|
| `RoomServiceTest` | 단위 (Mockito) | 53 | R1~R8 정상·오류 분기, 검사 순서, 정원 경계값(19명 통과·20명 거절), R3 Map 조립·0명 처리·카테고리 한 번 조회, 시작일 처리(2명 이상 시작·0명 닫기·이미 처리된 방 건너뛰기), R7 마지막 사람 취소, 만든 사람(`isCreator`), 정산 뒤 멤버·인원 판단 |
| `RoomLockFacadeTest` | 단위 | 8 | API별 락 키와 순서, 락이 필요 없는 경우(400·없는 초대 코드)는 락 없음 |
| `RoomLockConcurrencyTest` | 동시성 (실제 Redis) | 3 | 같은 방 동시 참여 2회 → 성공 1·409 1·서비스 1회 / 다른 두 방 동시 → 사용자 락에서 409 / 순차 요청 → 락 해제 확인 |
| `RoomSchedulerTest` | 단위 | 2 | 한 방이 실패해도 나머지 방 처리, 시작할 방이 없으면 처리 없음 |
| `RoomTest` | 단위 | 7 | 상태 전이 (`start`, `delete`)와 허용되지 않은 전이 예외 |
| `PeriodTypeTest` | 단위 | 9 | 기간별 상한선 허용 여부, 종료일 계산 |
| `StartDatePolicyTest` | 단위 | 6 | 시작일 범위 경계값 (오늘·내일·14일 뒤·15일 뒤) |
| `InviteCodeGeneratorTest` | 단위 | 2 | 8자리, 대문자·숫자만 |

- 합계 90개. 같은 폴더의 `RoomRankingControllerTest`, `RoomSchedulerClosedSettleTest`는 결과 파트 테스트입니다.
- 동시 요청은 `ExecutorService`(스레드 풀) + `CountDownLatch`(동시 출발)로 만들고, 서비스는 Mock으로 500ms 지연을 넣어 첫 요청이 락을 쥐고 있는 동안 두 번째 요청이 오게 했습니다.

#### 8.2 실제 호출 확인 (로컬, 12/1)
- R1·R2·R3·R4·R6·R7·R8 모두 IntelliJ HTTP Client로 호출해 정상·오류 응답 확인
- R1 두 번째 호출부터 카테고리 조회 SQL이 나가지 않고, Redis에 `cache:roomOptions::SimpleKey []` 생성 확인
- R7 마지막 사람 취소 → 방 `DELETED`, 참여 행 삭제, 같은 날 R6·R2 재시도 409 `REJOIN_NOT_ALLOWED_YET` 확인

---

### 9. 협업 내용

| 상대 파트 | 내용 |
|---|---|
| 회원·공통 | `LoginUser`, `RedisLockManager.executeWithLock`, `SliceResponse`, `Clock` 사용. 재참여 제한은 `User.restrictRejoin` / `User.canJoin` |
| 회원 탈퇴 (U6) | 모집 중인 방 참여는 `RoomLockFacade.leave`로 취소 (트랜잭션 밖에서 호출) |
| 결제 연동 | 통장 연결 여부 `PaymentLinkService.isLinked` (R2·R6) |
| 참여·결과 | `ParticipationRepository`를 함께 사용, 인원 부족으로 닫힌 방의 참여자 상태 `ROOM_CANCELED` 협의 |
| 카테고리 | 제외 가능 여부는 `Categories.excludable`을 읽기만 함. 카테고리 변경 시 `ROOM_OPTIONS` 캐시 무효화 |

---

### 10. 명세 v4.1과 다르게 정한 것 · 남은 것

| 항목 | 명세 | 구현 | 이유 · 상태 |
|---|---|---|---|
| 참여 상태 | `JOINED` | `ACTIVE` | 팀 schema·코드 기준 |
| R1 `startDateRange.to` | `null` [결정 필요 1] | 14일 뒤 날짜 | R2 검사와 같은 `StartDatePolicy`를 사용 |
| 만든 사람 (`creatorNickname`, `creator`, `isCreator`) | 응답에 포함 | **가장 먼저 참여한 사람** | `room`에 만든 사람 컬럼이 없어 첫 참여자로 판단. 만든 사람이 R7로 취소하면 행이 지워져 **다음 참여자가 만든 사람으로 표시**됨 (만든 사람에게 특별 권한은 없어 기능 영향은 없음) |
| 멤버 판단 (R4·R8) | 방 참여자 | 상태와 상관없이 **참여 기록이 있으면** 멤버 | 정산 뒤에도 참여자가 결과 방을 보게 하려고. 인원 부족으로 취소된 방(`ROOM_CANCELED`)이나 진행 중 포기한 사람도 비공개 방 상세·초대 코드를 볼 수 있음 |
| 초대 코드 충돌 | — | 생성 후 중복 확인 없음 | 36⁸가지라 확률이 매우 낮고, `UNIQUE` 제약이 마지막에 막음 |
| 시작일 스케줄러 실패 | — | 로그만 남김 | 실패한 방은 다음 실행에 다시 시도되지만 계속 실패하면 `RECRUITING`에 남음 → 실패 기록 테이블 + 재시도 검토 |

---

## 참여 · 지출 · 결과 · 보상

결제 서버에서 들어온 지출을 모아 보여주고, 챌린지가 끝나면 방마다 결과를 정산해 순위·통계·티어 점수를 만드는 부분입니다.

---

### 1. 담당 범위

| 기능 | 내용 |
|---|---|
| **지출** | 기간·카테고리별 지출 목록과 합계 (제외 카테고리 구분) |
| **대시보드** | 진행 중인 챌린지의 사용액, 남은 예산, 하루 권장 금액 |
| **포기** | 진행 중인 챌린지 포기 |
| **정산** | 종료된 방의 결과 확정, 순위·방 통계 계산, 티어 점수 지급 |
| **결과·랭킹** | 내 결과 조회, 방 랭킹 조회 |
| **카테고리** | 카테고리 관리 및 조회, 기본 카테고리 초기화, Redis 캐시 |
| **티어** | 정산 결과에 따른 점수 누적과 등급 조회 |

---

### 2. API

| ID | 메서드 · 경로 | 설명 | 권한 | 성공 |
|---|---|---|:---:|:---:|
| E6 | `GET /api/categories` | 카테고리 전체 조회 | 공개 | 200 |
| - | `GET /api/categories/{categoryId}` | 카테고리 단건 조회 *(명세 외)* | 공개 | 200 |
| - | `GET /api/categories/code?code=` | code로 카테고리 검색 *(명세 외)* | 공개 | 200 |
| - | `POST /api/categories` | 카테고리 추가 *(명세 외)* | ADMIN | 201 |
| - | `PUT /api/categories/{categoryId}` | 카테고리 수정 *(명세 외)* | ADMIN | 200 |
| - | `DELETE /api/categories/{categoryId}` | 카테고리 삭제, 사용 중이면 409 *(명세 외)* | ADMIN | 204 |
| E2 | `GET /api/expenses` | 내 지출 목록 + 합계 (`start`, `end`, `categoryId`, `page`, `size`) | USER | 200 |
| P1 | `GET /api/participations/dashboard` | 진행 중인 챌린지 대시보드 | USER | 200 |
| P2 | `PUT /api/participations/give-up` | 진행 중인 챌린지 포기 | USER | 200 |
| - | `GET /api/participations/me/results` | 내 정산 결과 목록 *(명세 외)* | USER | 200 |
| S1 | `GET /api/participations/me/results/{participationId}` | 정산 결과 단건 조회, 정산 전 409 | 본인 | 200 |
| S2 | `GET /api/rooms/{roomId}/ranking` | 방 랭킹, 정산 전 409 | 멤버 | 200 |
| - | `GET /api/users/me/Tier` | 내 티어 점수·등급 조회 *(명세 외)* | USER | 200 |

---

### 3. 정산

#### 3-1. 정산 흐름

방은 기간이 끝나면 바로 결과를 내지 않고, 정산 대기(SETTLING) 단계를 한 번 거칩니다.

```
 IN_PROGRESS ──(00:00 종료된 방 마감)──▶ SETTLING ──(00:01 정산)──▶ SETTLED
                                            │  ▲
                                            └──┘
                                   정산 실패 시 SETTLING 유지
                                   → 다음 날 00:01 재시도
```

| 시각 (KST) | 스케줄러 | 하는 일 |
|:---:|---|---|
| 00:00 | `closeRooms()` | 종료일이 지난 방을 `SETTLING`으로 바꿈 |
| 00:01 | `settleRooms()` | `SETTLING`인 방을 하나씩 정산하고 `SETTLED`로 바꿈 |

**방 하나 = 트랜잭션 하나**
스케줄러(트랜잭션 없음)가 방 id 목록을 돌며 `ResultService.settleRoom(roomId)`(`@Transactional`)을 호출합니다.

**한 방의 실패가 다른 방을 막지 않음**
방마다 `try-catch`로 감싸, 예외가 난 방만 롤백되고 나머지 방은 정산됩니다. 실패한 방은 `SETTLING`으로 남아 다음 날 다시 정산됩니다.

**두 번 정산되지 않음**
방 행을 비관적 락(`SELECT ... FOR UPDATE`)으로 잡은 뒤 상태가 `SETTLING`이 아니면 바로 끝냅니다. 이미 `SETTLED`인 방은 몇 번을 호출해도 결과가 다시 만들어지지 않습니다.

#### 3-2. 정산 규칙

참여자(포기자 포함) 한 명마다 아래 순서로 계산합니다.

##### (1) 금액 계산

| 항목 | 계산 |
|---|---|
| 사용액 | 방의 제외 카테고리가 **아닌** 지출 합계 (취소된 결제 제외) |
| 제외액 | 제외 카테고리 지출 합계 |
| 절약액 | 예산 - 사용액 |

##### (2) 랭킹 반영 여부

위에서부터 먼저 걸리는 사유 하나만 기록합니다.

| 순서 | 조건 | 결과 |
|:---:|---|---|
| 1 | 챌린지를 포기함 | 제외 `GAVE_UP` |
| 2 | 결제 통장 연결을 해제함 | 제외 `UNLINKED` |
| 3 | 절약액 < 0 (예산 초과) | 제외 `OVER_BUDGET` |
| - | 위에 해당 없음 | **랭킹 반영** |

##### (3) 순위

- 반영자를 절약액 내림차순으로 정렬합니다.
- 절약액이 같으면 같은 순위, 다음 순위는 실제 위치로 건너뜁니다. 예: `1, 2, 2, 4`
- 제외자는 순위 없이 제외 사유만 저장합니다.

##### (4) 방 통계

- 반영자의 사용액으로 최대·최소·평균·중앙값을 계산해 `room_result_stats`에 저장합니다. (소수점 버림)
- 반영자가 0명이면 통계 값은 모두 `null`입니다.
- 정산 결과는 이후 바뀌지 않으므로, 조회할 때마다 계산하지 않고 정산 때 한 번 계산해 저장해 둡니다.

##### (5) 티어 점수

반영자는 순위에 따라 점수를 받습니다. 1등은 항상 20점이고, 순위가 낮을수록 줄어듭니다. 포기하면 20점을 잃습니다.

```
점수 = 20 × (반영 인원 - 순위 + 1) ÷ 반영 인원   
```

| 등급 | BRONZE | SILVER | GOLD | PLATINUM |
|---|:---:|:---:|:---:|:---:|
| 누적 점수 | 0 ~ 29 | 30 ~ 89 | 90 ~ 149 | 150 ~ |

- 티어는 저장하지 않고 누적 점수로 계산합니다. 점수와 등급이 어긋날 일이 없고, 기준이 바뀌어도 `Tier` enum만 고치면 됩니다.
- 정산 대기 중에 탈퇴한 회원은 결과와 순위는 그대로 남기되 점수는 주지 않습니다.

##### (6) 마무리

남아 있는 `ACTIVE` 참여를 `COMPLETED`로, 방을 `SETTLED`로 바꿉니다.

---

### 4. 랭킹 조회

| 항목 | 내용 |
|---|---|
| 조회 권한 | 정산이 끝난 방의 **멤버만** 볼 수 있습니다. |
| 검사 순서 | 방 존재 `404` → 멤버 여부 `403` → 정산 여부 `409`. 멤버가 아니면 정산 상태도 알려주지 않습니다. |
| 공개 범위 | 다른 참여자의 지출 내역과 사용액은 내려주지 않고, **순위·닉네임·절약액**만 보여줍니다. |
| 탈퇴 회원 | 닉네임 대신 `탈퇴한 사용자`로 표시합니다. |
| 쿼리 | 결과·참여·회원을 `fetch join`으로 한 번에 가져와, 한 페이지 조회에 쿼리 **2번**(본문 + 개수)만 나갑니다. |

---

### 5. 챌린지 포기

진행 중인 챌린지를 포기하면 랭킹에서 빠지고, 남은 인원이 1명 이하가 되면 방 자체를 취소합니다. 여러 명이 동시에 포기할 수 있기 때문에 방 행에 비관적 락을 걸고 처리합니다.

#### 5-1. 처리 흐름

```
[포기 요청]
    │
    ▼
① 내 진행 중 참여의 방 id 조회
    │
    ▼
② 방 잠금 (SELECT ... FOR UPDATE)   ← 같은 방의 다른 요청은 여기서 대기
    │
    ▼
③ 잠금 후 내 참여를 다시 조회        ← 최신 상태 기준으로 판단
    │
    ▼
④ 방 상태 확인
    ├─ RECRUITING      → 409 ROOM_NOT_STARTED
    ├─ IN_PROGRESS 외  → 409 진행 중이 아님
    └─ IN_PROGRESS
          │
          ▼
⑤ 포기 처리: GIVEN_UP · 랭킹 제외 · 재참여 제한 · 20점 차감
          │
          ▼
⑥ 남은 ACTIVE 인원 확인
    ├─ 2명 이상 → 그대로 진행
    ├─ 1명      → 남은 1명 ROOM_CANCELED + 방 삭제
    └─ 0명      → 방 삭제
          │
          ▼
⑦ 커밋 → 잠금 해제 → 기다리던 요청이 이어서 처리
```

#### 5-2. 락이 없으면 생기는 문제

남은 인원 처리는 "내가 포기한 뒤 몇 명이 남았는가" 를 세서 결정합니다. 그런데 두 명이 동시에 포기하면, 각 트랜잭션은 상대의 포기가 아직 커밋되지 않은 상태를 보고 인원을 셉니다.

**예시 1. 3명(A, B, C) 중 A와 B가 동시에 포기**

| 시점 | A의 트랜잭션 | B의 트랜잭션 |
|:---:|---|---|
| 1 | A를 `GIVEN_UP`으로 변경 | B를 `GIVEN_UP`으로 변경 |
| 2 | ACTIVE = 2 (B, C) ← B의 포기가 안 보임 | ACTIVE = 2 (A, C) ← A의 포기가 안 보임 |
| 3 | 2명 남음 → 아무것도 안 함 | 2명 남음 → 아무것도 안 함 |

> 결과: 실제로는 C 혼자 남았는데 방이 취소되지 않습니다.

**예시 2. 2명(A, B)이 동시에 포기**

| 시점 | A의 트랜잭션 | B의 트랜잭션 |
|:---:|---|---|
| 1 | A를 `GIVEN_UP`으로 변경 | B를 `GIVEN_UP`으로 변경 |
| 2 | ACTIVE = 1 → 남은 사람은 **B** | ACTIVE = 1 → 남은 사람은 **A** |
| 3 | B를 `ROOM_CANCELED`로 변경 | A를 `ROOM_CANCELED`로 변경 |

> 결과: 둘 다 포기했는데 서로를 "남은 사람"으로 처리해 포기 기록이 덮어써질 수 있습니다.

#### 5-3. 방 행 비관적 락으로 해결

같은 방의 포기 요청이 한 줄로 서서 하나씩 처리됩니다.

| 시점 | A의 트랜잭션 | B의 트랜잭션 |
|:---:|---|---|
| 1 | 방 잠금 획득 | 방 잠금 대기 |
| 2 | A 포기, ACTIVE = 2 (B, C) → 그대로 | (대기) |
| 3 | 커밋, 잠금 해제 | 방 잠금 획득 |
| 4 | | B 포기, ACTIVE = **1** (C) ← A의 포기가 보임 |
| 5 | | C를 `ROOM_CANCELED`, 방 삭제 |

> **결과:** 올바른 결과가 나옵니다.

- **정산과도 순서가 보장됩니다.** 정산(`settleRoom`)도 같은 방 행을 잠그기 때문에, 포기와 정산이 겹치면 한쪽이 끝난 뒤에 다른 쪽이 최신 상태를 보고 처리합니다.

#### 5-4. 같은 사람이 포기 버튼을 두 번 누르면

두 요청이 모두 ①(방 id 조회)을 통과해도, 두 번째 요청은 잠금을 기다렸다가 ③에서 내 참여를 **다시** 조회합니다. 이때는 이미 포기 처리가 커밋되어 진행 중인 참여가 없으므로 `PARTICIPATION_NOT_FOUND`로 끝납니다.

> 잠금 전에 조회한 참여 정보를 그대로 썼다면 점수가 두 번 차감되었을 것입니다.

---

### 6. 카테고리

서버가 시작될 때 `InitCategoryDataRunner`가 기본 카테고리를 넣습니다. 이미 같은 `code`가 있으면 건너뛰어서, 재시작해도 중복으로 들어가지 않습니다.

| code | 이름 | 결제 업종 코드 |
|---|---|:---:|
| `UTILITY` | 공과금 | 1111 |
| `RENT` | 주거비 | 2222 |
| `TELECOM` | 통신비 | 3333 |
| `TRANSPORT` | 교통비 | 4444 |
| `FOOD` | 식비 | 5812 |
| `CAFE` | 카페비 | 5814 |
| `SHOPPING` | 쇼핑비 | 5311 |
| `LIVING` | 생활용품비 | 5411 |

- 모든 카테고리는 방을 만들 때 "절약 대상에서 제외"로 고를 수 있습니다.
- 카테고리 목록은 Redis에 캐시합니다. 추가·수정·삭제할 때와 서버 시작 때 카테고리 캐시와 방 만들기 선택지 캐시를 함께 비웁니다.
- 방의 제외 카테고리나 지출에서 쓰이는 카테고리는 삭제할 수 없습니다 (`409`).

---

### 7. 지출

지출은 사용자가 직접 입력하지 않고, 결제 서버(MockPay)가 보내는 승인·취소 웹훅으로만 기록됩니다. 결제 수신 API(X1·X2)가 요청을 받아 검증한 뒤 `ExpenseService`를 호출합니다.

```
MockPay ──X1 승인──▶ 결제 수신 API     ──▶ ExpenseService.recordPayment()     → 지출 저장
MockPay ──X2 취소──▶ 결제 수신 API     ──▶ ExpenseService.cancelByPaymentTx() → 취소 표시
사용자  ──E2 조회──▶ ExpenseController ──▶ ExpenseService.findMyExpenses()    → 목록 + 합계
```

#### 7-1. 결제 기록 `recordPayment`

```
[승인 결제 수신]
    │
    ▼
① 같은 paymentTxId가 이미 있나?
    ├─ 있음 → 기존 지출 id 반환 (새로 저장하지 않음)
    └─ 없음
          │
          ▼
② 참여 조회 ── 없음 → 404 PARTICIPATION_NOT_FOUND
          │
          ▼
③ 방이 IN_PROGRESS인가? ── 아님 → 409 (기록하지 않음)
          │
          ▼
④ 카테고리 조회 ── 없음 → 404 CATEGORY_NOT_FOUND
          │
          ▼
⑤ 지출 저장 (결제 시각은 KST로 변환) → 지출 id 반환
```

**같은 결제가 두 번 와도 한 번만 기록 (멱등성)**
웹훅은 네트워크 문제로 재전송될 수 있습니다. `paymentTxId`(거래 ID)로 이미 기록된 결제인지 먼저 확인하고, 있으면 에러 대신 기존 지출 id를 돌려줍니다. 결제 서버는 성공 응답을 받으니 더 이상 재전송하지 않습니다.

**진행 중인 챌린지에서만 기록**
시작 전이거나 이미 끝난 방의 결제는 지출로 남기지 않습니다.


#### 7-2. 결제 취소 `cancelByPaymentTx`

| 상황 | 처리 | 결과 |
|---|---|---|
| 해당 거래 ID의 지출이 없음 | 아무것도 안 함 | `NOT_FOUND` |
| 방이 `IN_PROGRESS` | `canceled_at`에 취소 시각 기록 | `CANCELED` |
| 방이 진행 중이 아님 (정산 대기·정산 완료 등) | 아무것도 안 함 | `ALREADY_SETTLED` |

- **지출을 지우지 않고 취소 시각만 남깁니다 (소프트 취소).** 언제 결제되고 언제 취소됐는지 기록이 남고, 집계·목록 조회에서는 `canceled_at IS NULL`인 지출만 셉니다.
- **결과를 예외가 아닌 enum으로 돌려줍니다.** 취소 수신 API가 결과에 따라 응답 코드를 정할 수 있도록, 상황을 `ExpenseCancelResult`로 구분해 넘깁니다.
- **결과가 확정된 방의 결제는 취소해도 지출에 반영하지 않습니다.** 정산 결과를 바꾸지 않기 위해서입니다.

#### 7-3. 지출 목록 `findMyExpenses` (E2)

| 파라미터 | 처리 |
|---|---|
| `start` | 그날 **00:00 (KST)** 부터 |
| `end` | **다음 날 00:00 (KST) 전까지** → 종료일 하루 전체가 포함됨 |
| `categoryId` | 없으면 전체 카테고리 |
| `page` | 음수면 0으로 |
| `size` | 1 ~ 100 사이로 제한 |

- **조회 범위는 내 모든 참여의 지출입니다.** 방 하나가 아니라 지금까지 참여한 모든 챌린지의 지출이 대상이고, 사용자는 로그인 정보로 식별합니다.
- **목록은 `Slice`를 씁니다.** "다음 페이지가 있는지"만 알면 되므로 전체 개수를 세는 쿼리가 필요 없습니다.
- **제외 여부는 저장하지 않고 조회할 때 계산합니다.** 각 지출의 카테고리가 그 방의 제외 카테고리에 포함되는지 쿼리에서 판단해 `excluded`로 내려줍니다.

**응답 예시**

```json
{
  "totalUsed": 9000,
  "totalExcluded": 55000,
  "content": [
    {
      "expenseId": 10,
      "amount": 9000,
      "categoryName": "식비",
      "merchantName": "김밥천국",
      "spentAt": "2026-12-01T12:30:00+09:00",
      "excluded": false
    }
  ],
  "page": 0,
  "size": 20,
  "hasNext": false
}
```
---
### 8. 대시보드

진행 중인 챌린지에서 지금까지 얼마를 썼고, 남은 기간 동안 하루에 얼마씩 쓰면 되는지 보여줍니다.

#### 8-1. 처리 흐름

```
[대시보드 요청]
    │
    ▼
① 로그인 사용자의 진행 중인 참여 조회 ── 없음 → 404 PARTICIPATION_NOT_FOUND
    │
    ▼
② 방이 IN_PROGRESS인가? ── 아님 → 409 ROOM_NOT_PROGRESS
    │
    ▼
③ 사용액·제외액 집계 
    │
    ▼
④ 남은 예산, 남은 일수, 하루 권장 금액 계산 → 응답
```
#### 8-2. 계산 방법

| 항목 | 계산 | 비고 |
|---|---|---|
| 사용액 | 방의 제외 카테고리가 **아닌** 지출 합계 | 취소된 결제 제외 |
| 제외액 | 제외 카테고리 지출 합계 | 예산 계산에 들어가지 않음 |
| 남은 예산 | 예산 - 사용액 | 예산을 넘으면 **음수** |
| 남은 일수 | 오늘부터 마지막 날까지 일수 (**오늘 포함**) | 마지막 날이면 1 |
| 하루 권장 금액 | 남은 예산 ÷ 남은 일수 | 정수 나눗셈(내림), 예산을 넘었으면 0 |

#### 8-3. 응답 예시

```json
{
  "roomId": 7,
  "budgetLimit": 300000,
  "usedAmount": 120000,
  "excludedAmount": 30000,
  "remaining": 180000,
  "startDate": "2026-12-01",
  "endDate": "2026-12-31",
  "remainingDays": 10,
  "dailyRecommended": 18000
}
```

---

### 9. 테스트

컨트롤러는 `@WebMvcTest`로 웹 계층만 띄우고 서비스는 Mockito mock으로 바꿔서 테스트했습니다. DB·Redis 없이 실행되고, 요청이 컨트롤러에 제대로 들어가서 응답이 명세 모양대로 나오는지만 봅니다.

| 파일 | 대상 | 테스트 수 | 주요 확인 내용 |
|---|---|:---:|---|
| `CategoryCRUDTest` | 카테고리 API 6개 | 16 | 목록·단건·code 검색 응답, 관리자만 추가·수정·삭제(일반 사용자 403), 입력 검증(400), 없는 카테고리 404, 사용 중인 카테고리 삭제 409 |
| `ExpenseControllerTest` | E2 지출 목록 | 10 | 합계 + 목록 + 페이지 정보가 한 단계로 펼쳐진 응답 모양, 쿼리 파라미터 바인딩과 기본값, `userId`를 넣어도 로그인 사용자로만 조회, 날짜 누락·순서 오류·형식 오류 400 |
| `ParticipationControllerTest` | P1, P2, 내 결과 목록, S1 | 16 | 진행 중·시작 전 대시보드 응답, 포기 성공과 상태별 409, 반영자·제외자 결과의 순위/제외 사유 표시, 남의 결과 403, 정산 전 409 |
| `RoomRankingControllerTest` | S2 방 랭킹 | 9 | 동점 순위(1, 2, 2, 4)와 `isMe` 표시, 다른 참여자의 사용액·id가 응답에 없는지, 멤버 아님 403, 정산 전 409, 없는 방 404 |
| `TierTest` | 내 티어 조회 | 4 | 점수와 등급 응답, 로그인 사용자 id로만 조회, 사용자 없음 404 |
| `RoomSchedulerClosedSettleTest` | 정산 스케줄러 | 6 | 00:00 마감은 `closeRoom()`만 호출, 00:01 정산은 `SETTLING` 방만 순서대로 정산, 한 방이 실패해도 나머지 방은 정산 |

---

## 티어 파트 (Tier)


---

### 1. 파트 소개

회원의 `tier_score`로 티어를 계산하고, 포기·정산에서 점수가 바뀌는지를 웹과 Mock_Pay 연동으로 검증했습니다.

- 티어는 DB에 저장하지 않고 점수에서 매번 구합니다 (`User.getTier()` → `Tier.from(score)`).
- 점수는 `users.tier_score`에 저장합니다.
- 이 문서의 범위: 티어 규칙, 조회 API, 점수 반영 검증, 웹 경로 정리, 연동 테스트용 시드.
- 통장 연결 검증과 트랜잭션은 [README_Transactional.md](#트랜잭션--통장-연결-검증-파트-transactional)를 봅니다.

| 티어 | 시작 점수 |
|:---|:---:|
| BRONZE | 0 |
| SILVER | 30 |
| GOLD | 90 |
| PLATINUM | 150 |

---

### 2. 실행 시 필요한 설정

티어 자체에 필요한 환경 변수는 없습니다. 웹 + Mock_Pay 연동으로 확인할 때만 아래가 필요합니다.

| 항목 | 내용 |
|:---|:---|
| MySQL, Redis | 로컬에서 켜져 있어야 합니다 (`docker start kdt-mysql kdt-redis`) |
| Mock_Pay | 포트 8081. 결제 승인으로 지출을 만들 때 필요 |
| 시드 | `seed.sql`, 순서는 `MOCKPAY_TEST_NOTES.md`를 따름 |

---

### 3. API

#### 3.1 티어 조회

`GET /api/users/me/Tier` (로그인 필요, 경로의 `Tier`는 대문자)

| 정상 응답 | 오류 |
|:---|:---|
| 200 `{ "score": 45, "Tier": "SILVER" }` | 401 로그인 필요 |

웹은 헤더와 마이페이지 카드에서 이 API를 부릅니다 (`js/tier.js`).

#### 3.2 점수가 바뀌는 경우

| 경우 | 변화 | 위치 |
|:---|:---|:---|
| 진행 중인 챌린지 포기 | **-20** (0 아래로 내려가지 않음) | `ParticipationService.giveUp` |
| 방 정산 (`SETTLED`) | 순위 반영자에게 `20 × (반영 인원 − 순위 + 1) ÷ 반영 인원` (정수 나눗셈) | `ResultService.settleRoom` |

- 정산 점수는 **순위에 반영된 사람만** 받습니다. 아래는 순위에서 제외됩니다.

| 제외 사유 | 뜻 |
|:---|:---|
| `GAVE_UP` | 포기 |
| `UNLINKED` | 통장 연결이 없거나, 해제 후 재연결 |
| `OVER_BUDGET` | 예산 초과 |

- 예) 3명이 모두 반영되면 1등 +20, 2등 +13, 3등 +6. 동점이면 같은 순위, 같은 점수.
- Mock_Pay 결제는 지출만 기록하고 점수를 직접 바꾸지 않습니다. 결제로 쓴 금액이 정산 순위에 영향을 줍니다.
- 정산은 `RoomScheduler`(00:00 마감, 00:01 정산)만 실행하고 호출하는 API가 없습니다. 그래서 테스트에서 서비스를 직접 호출합니다.

---

### 4. 검증

#### 4.1 테스트 실행

MacOS / Linux

```bash
./gradlew test --tests "*TierScoreIntegrationTest"
```

Windows

```bash
.\gradlew.bat test --tests "*TierScoreIntegrationTest"
```

로컬 MySQL이 필요하고, 테스트마다 롤백합니다.

| 테스트 | 종류 | 개수 | 확인 내용 |
|:---|:---|:---:|:---|
| `TierScoreIntegrationTest` | `@SpringBootTest` (서비스 직접 호출) | 11 | 순위별 점수(+20/+13/+6), 동점, 티어 경계(SILVER 30, GOLD 90), 예산 초과·통장 미연결 제외, 취소 결제 제외, 포기 -20과 0점 하한, 포기 후 정산 |

#### 4.2 웹에서 실제 확인

| 시나리오 | 결과 |
|:---|:---|
| Mock_Pay 결제 승인 후 정산 | 25점 → 45점, 마이페이지에 `SILVER 45점` 표시 |
| 챌린지 포기 | 45점 → 25점, `BRONZE`로 내려감 |
| 시드 더미 포함 정산 | 세 명 모두 순위 반영 (나 +20, dummyA +13, dummyB +6) |

---

### 5. 작업 상세

#### 5.1 구현 현황

✅ 완료 · ⬜ 미완료

| 번호 | 기능 | 상태 |
|:---:|:---|:---:|
| T1 | 점수 → 티어 계산, 조회 API | ✅ |
| T2 | 포기 시 -20 (하한 0) | ✅ |
| T3 | 정산 시 순위별 점수 | ✅ |
| T4 | 점수 반영 통합 테스트 | ✅ |
| T5 | 웹 경로를 백엔드에 맞춤 | ✅ |
| T6 | 시드 더미 통장 연결, 재실행 가능 | ✅ |

#### 5.2 점수 반영을 확인할 방법이 없었음

- 문제: 정산이 스케줄러에서만 실행되고 호출 API가 없어서, 포기와 정산으로 점수가 바뀌는지 바로 확인할 수 없었습니다.
- 해결: 서비스를 직접 호출하는 `TierScoreIntegrationTest`(11개)를 추가했습니다.

#### 5.3 웹과 백엔드 경로 정리

대시보드가 "대상을 찾을 수 없습니다."를 띄우고 포기 버튼이 동작하지 않았습니다. 웹이 `/api/participations/{pid}/...` 형태로 호출했는데 백엔드에는 그 경로가 없었습니다. 백엔드가 기준이므로 웹(`static/js/pages/`)을 맞췄습니다.

| 기능 | 백엔드 API | 웹 변경 |
|:---|:---|:---|
| 챌린지 포기 | `PUT /api/participations/give-up` | `PATCH .../{pid}/give-up`에서 변경 |
| 대시보드 | `GET /api/participations/dashboard` (id 없음, 로그인 사용자 기준) | `.../{pid}/dashboard`에서 변경 |
| 지출 목록 | `GET /api/expenses?start=&end=&categoryId=&page=&size=` (`start`, `end` 필수) | 날짜를 고르면 그 하루, 아니면 방 전체 기간으로 조회 |
| 결과 | `GET /api/participations/me/results/{participationId}` | 사용액 필드를 `myUsedAmount`에서 `usedAmount`로 변경 |

- 지출 목록은 경로뿐 아니라 응답 모양도 달라서 `start`/`end` 기간 파라미터를 쓰도록 바꿨습니다.
- 변경 파일: `dashboard.js`, `result.js`, `room.js`

#### 5.4 시드(`seed.sql`) 보완

- 문제 1: 더미(dummyA, dummyB)에게 통장 연결이 없어서 정산 때 `UNLINKED`로 순위에서 빠졌습니다. 내가 유일한 반영자가 되어 점수 계산을 확인하기 어려웠습니다.
- 문제 2: 정산이 끝난 방은 `challenge_result`가 `participation`을 외래키로 잡고 있어서, 시드를 다시 실행하면 방 삭제에서 실패했습니다. `MOCKPAY_TEST_NOTES.md`의 정리 SQL도 마찬가지였습니다.
- 해결: 더미에게 `payment_link`(`ACTIVE`)를 추가하고, 방을 지우기 전에 `challenge_result`와 `room_result_stats`를 먼저 지웁니다. 정리 구간 SQL도 같이 고쳤습니다.

#### 5.5 협업 내용

| 상대 파트 | 내용 |
|:---|:---|
| 모의 결제 서버(Mock_Pay) | 결제 승인 → 지출 기록 → 정산 순위로 이어지는 흐름을 웹에서 확인 |
| 참여·정산 | 점수 규칙은 `ParticipationService`, `ResultService`를 그대로 두고 테스트만 추가 |
| 웹 | 백엔드 API를 기준으로 호출 경로 수정 |

#### 5.6 남은 것

- `src/main/resources/README.md`(웹 README)의 "강제 시작/정산 API" 안내는 코드에서 찾지 못했습니다. 확인 후 수정이 필요합니다.

---

## 트랜잭션 · 통장 연결 검증 파트 (Transactional)


---

### 1. 파트 소개

통장 연결(`POST /api/payment-links`)에서 **Mock_Pay에 실제로 있는 통장 번호만** 연결되게 하고, 그 과정의 트랜잭션과 동시 요청을 정리했습니다.

- 사용 기술: Spring Boot, Spring Data JPA, `TransactionOperations`, `RestClient`, HikariCP
- 이 문서의 범위: 통장 연결 검증, `PaymentLinkService.link()`의 트랜잭션 설계, 동시 요청 409 처리, 트랜잭션 점검 결과.
- 티어 점수와 웹 경로는 [README_Tier.md](#티어-파트-tier)를 봅니다.

| 위치 | 내용 |
|:---|:---|
| `payment/client/MockPayAccountClient` | Mock_Pay에 번호 하나를 물어봄 (신규) |
| `payment/service/PaymentLinkService` | 연결·조회·해제, 3단계 `link()` |
| `global/error/ErrorCode` | `FINTECH_ACCOUNT_NOT_FOUND`, `PAYMENT_PROVIDER_UNAVAILABLE` 추가 |
| Mock_Pay `Account/*` | 통장 조회 API M8 추가 (별도 저장소) |

---

### 2. 실행 시 필요한 설정

#### 2.1 환경 변수

| 이름 | 설명 | 기본값 |
|:---|:---|:---|
| `MOCK_PAY_BASE_URL` | Mock_Pay 주소 (`application.yaml`의 `payment.mock-pay.base-url`) | `http://127.0.0.1:8081` |

- 연결 요청 타임아웃: 연결 2초, 응답 3초.
- **Mock_Pay를 먼저 켜야 합니다.** 꺼져 있거나 M8이 없는 옛 버전이면 모든 통장 연결이 막힙니다.

#### 2.2 배포·실행 시 주의

- **Mock_Pay와 팀 서버를 함께 올려야 합니다.** 팀 서버만 새 코드이고 Mock_Pay가 옛 버전이면 조회가 404로 나와 모든 연결이 막힙니다.
- 통장을 연결하려면 Mock_Pay가 켜져 있어야 합니다 (꺼져 있으면 503).

---

### 3. API

#### 3.1 통장 연결 L1

`POST /api/payment-links`

팀 서버가 입력된 번호 하나를 Mock_Pay에 보내 존재 여부를 묻고 응답 코드만 봅니다. 계좌 목록은 가져오지 않습니다.

```
웹: 번호 입력 → 팀 서버 → GET {Mock_Pay}/mock-pay/accounts/{번호}
                              200 → 연결 / 404 → 거절 / 연결 불가·5xx → 거절
```

| 순서 | 검사 | 응답 |
|:---:|:---|:---|
| 1 | 이미 연결된 통장이 있음 | 409 `ALREADY_LINKED` |
| 2 | 다른 사용자가 쓰는 번호 | 409 `FINTECH_NUM_IN_USE` |
| 3 | **Mock_Pay에 없는 번호** | **404 `FINTECH_ACCOUNT_NOT_FOUND`** |
| 3 | **Mock_Pay에 연결할 수 없음** (꺼짐, 타임아웃, 5xx) | **503 `PAYMENT_PROVIDER_UNAVAILABLE`** (확인 못 하면 연결하지 않음) |
| 4 | 통과 | 201, 해제했던 회원은 같은 행을 다시 `ACTIVE`로 되살림 |

- 해제 후 재연결도 같은 검사를 받습니다.
- 웹(`link.html`)은 서버가 준 `message`를 입력칸 아래에 그대로 보여 줍니다.

#### 3.2 Mock_Pay 쪽에 추가된 API (M8)

`GET /mock-pay/accounts/{fintechUseNum}`

| 응답 | 의미 |
|:---|:---|
| 200 | 통장 정보 (`fintechUseNum`, `ownerName`, `bankName`, `balance`, `createdAt`) |
| 404 `ACCOUNT_NOT_FOUND` | 없는 번호 |
| 400 `VALIDATION_ERROR` | 24자리 숫자가 아님 |

`MockPayAccountClient.exists()`는 200이면 `true`, 404면 `false`, 그 외 통신 오류는 503으로 바꿉니다.

---

### 4. 검증

#### 4.1 테스트 실행

MacOS / Linux

```bash
./gradlew test --tests "*PaymentLink*" --tests "*MockPayAccountClientTest"
```

Windows

```bash
.\gradlew.bat test --tests "*PaymentLink*" --tests "*MockPayAccountClientTest"
```

`PaymentLinkRaceTest`, `PaymentLinkConnectionTest`는 로컬 MySQL이 필요합니다.

| 테스트 | 종류 | 개수 | 확인 내용 |
|:---|:---|:---:|:---|
| `MockPayAccountClientTest` | JDK `HttpServer` 가짜 서버 | 5 | 200 true, 404 false, 5xx·연결 실패 → 503 |
| `PaymentLinkServiceTest` | 단위 (Mockito) | 22 | 검사 순서, Mock_Pay 확인이 트랜잭션 밖에서 실행됨, 재검사, 유니크 제약 → 409 매핑 |
| `PaymentLinkControllerTest` | 컨트롤러 (`@MockitoBean` 클라이언트) | 9 | 201/404/409/503 응답 (닉네임은 실행마다 무작위) |
| `PaymentLinkConnectionTest` | `@SpringBootTest` + 1.5초 느린 가짜 Mock_Pay | 1 | 대기 중 Hikari 사용 중 커넥션 0 (대조군 1) |
| `PaymentLinkRaceTest` | `@SpringBootTest` + 실제 MySQL | 10 | 두 경우 × 5회, 매번 하나 성공 · 하나 409 |
| Mock_Pay `AccountServiceTest` | 단위 | 2 | 조회 성공, 없는 번호 404 |

#### 4.2 웹에서 실제 확인

- 임의 번호 입력: 404와 안내 메시지가 나오고 연결되지 않음
- Mock_Pay에서 발급한 번호: `ACTIVE`로 연결됨

---

### 5. 작업 상세

#### 5.1 구현 현황

✅ 완료 · ⬜ 미완료

| 번호 | 기능 | 상태 |
|:---:|:---|:---:|
| V1 | Mock_Pay 통장 조회 API (M8) | ✅ |
| V2 | 연결 시 존재 확인 (404 / 503) | ✅ |
| V3 | 외부 호출 중 DB 커넥션 미점유 (3단계 `link()`) | ✅ |
| V4 | 동시 요청 시 409 매핑 | ✅ |
| V5 | 트랜잭션 후속 개선 | ⬜ (아직 하지 않음) |

#### 5.2 아무 24자리 번호나 연결됐음

- 문제: Mock_Pay에서 만들지 않은 번호도 연결됐습니다. 정산 때 그 사용자의 결제는 들어올 수 없는데도 연결 상태였습니다.
- 해결: Mock_Pay에 M8을 추가하고, 팀 서버가 `MockPayAccountClient`로 번호 하나를 물어봅니다. 없으면 404, 확인 불가면 503으로 거절합니다.

#### 5.3 외부 호출 중 DB 커넥션 점유

`link()`는 Mock_Pay 응답을 기다리는 동안 DB 커넥션을 잡지 않도록 세 단계로 나뉩니다.

| 단계 | 하는 일 | 트랜잭션 |
|:---:|:---|:---|
| 1 | 빠른 검사: 이미 연결됨(409), 남이 쓰는 번호(409). 걸리면 Mock_Pay를 부르지 않음 | 없음 (조회마다 커넥션 즉시 반환) |
| 2 | Mock_Pay 확인: 없으면 404, 확인 불가면 503 | **없음** |
| 3 | 검사를 한 번 더 하고 저장 (새로 연결 또는 재연결) | 쓰기 트랜잭션 (`TransactionOperations`) |

- 문제: Mock_Pay 확인을 `link()`의 DB 트랜잭션 안에서 하면, Mock_Pay가 느릴 때 그동안 커넥션을 계속 잡습니다.
- **처음 시도가 틀렸음**: `@Transactional(propagation = SUPPORTS)`로 해결했다고 생각했지만, 실제 풀을 재 보니 대기 중 커넥션 1개를 그대로 잡고 있었습니다. 트랜잭션이 없어도 메서드 범위 동안 영속성 컨텍스트가 묶여서 먼저 빌린 커넥션이 반환되지 않습니다. 목 트랜잭션 단위 테스트로는 잡지 못했습니다.
- 해결: `link()`와 클래스에서 `@Transactional`을 걷고 위 3단계로 나눴습니다. 필요한 메서드(`get`, `unlink`, `isLinked`)에만 각각 붙입니다. `spring.jpa.open-in-view: false`입니다.
- 검증: `PaymentLinkConnectionTest`가 대기 중 Hikari 사용 중 커넥션을 측정합니다. 결과 0, 대조군(직접 빌림) 1.

#### 5.4 동시 요청 시 서버 오류

- 문제: 두 요청이 동시에 들어오면 둘 다 재검사를 통과하고 DB 유니크 제약(`uk_payment_link_user`, `uk_payment_link_fintech`)에서 걸려 500이 났습니다. 처음에는 "재검사로 틈이 아주 좁다"고 판단했지만 틀렸습니다.
- 해결: `DataIntegrityViolationException`을 잡아 먼저 커밋된 쪽 상태를 다시 조회하고, 같은 의미의 409(`ALREADY_LINKED`, `FINTECH_NUM_IN_USE`)로 응답합니다. 둘 다 아니면 원인이 다르므로 그대로 올립니다.
- 검증: `PaymentLinkRaceTest`가 매번 "하나 성공, 하나 409"를 확인합니다. 매핑을 끄면 10번 모두 500으로 실패하는 것도 확인했습니다.

#### 5.5 협업 내용

| 상대 파트 | 내용 |
|:---|:---|
| 모의 결제 서버(Mock_Pay) | M8 `GET /mock-pay/accounts/{번호}` 추가 (`AccountController`, `AccountService`, `AccountServiceTest`, `README.md`). 함께 배포 필요 |
| 방·참여 | 통장 연결 여부 `PaymentLinkService.isLinked` 유지, 해제 시 `markRankingExcludedIfInProgress` 유지 |

#### 5.6 변경된 파일

| 저장소 | 파일 |
|:---|:---|
| 팀 서버 | `payment/client/MockPayAccountClient.java`(신규), `payment/service/PaymentLinkService.java`, `global/error/ErrorCode.java`, `application.yaml` |
| 팀 서버 (테스트) | `MockPayAccountClientTest`, `PaymentLinkConnectionTest`, `PaymentLinkRaceTest`(이상 신규), `PaymentLinkServiceTest`, `PaymentLinkControllerTest` |
| 팀 서버 (문서) | `MOCKPAY_TEST_NOTES.md` (404, 503, `MOCK_PAY_BASE_URL` 추가) |
| Mock_Pay | `Account/Controller/AccountController.java`, `Account/Service/AccountService.java`, `AccountServiceTest`(신규), `README.md` |

#### 5.7 트랜잭션 점검 결과와 후속 제안 (아직 하지 않음)

코드를 읽고 판단한 내용이라 재현 테스트부터 만드는 것을 권합니다.

| 대상 | 문제 | 제안 |
|:---|:---|:---|
| `User` 엔티티 | 모든 컬럼을 덮어쓰는 UPDATE라, 정산과 닉네임 변경이 겹치면 한쪽 값이 되살아날 수 있음 (`@Version`도 없음) | `@DynamicUpdate` |
| `RoomService.join`, `leave`, `startRoom` | `findById`만 써서 DB 행 잠금 없이 TTL 3초 Redis 락에만 의존. DB가 느리면 정원을 넘길 수 있음 | `findByIdForUpdate` (`giveUp`, `settleRoom`은 이미 사용) |
| `ResultService.closeRoom` | 한 트랜잭션에 잠금도 방별 격리도 없음 | 방마다 트랜잭션과 잠금, 실패 격리 (`settleRoom`과 같은 방식) |
| 결제 수신 X1 | Redis `PROCESSING` 표시 후 서버가 죽는 틈 | 알려진 trade-off로 유지 |
