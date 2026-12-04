# 모의 결제 서버 파트 (mock-pay)

> 모의 결제 서버 README
> 가짜 통장·입금·결제 API 8개(M1~M8), 우리 서버로 보내는 결제 승인(X1)·취소(X2) 전송, 타임아웃 망취소, 가짜 우리 서버(stub), 웹 콘솔

---

## 1. 파트 소개
- 우리 서버(가계부 서버)에 **결제 이벤트를 보내 주는 가짜 결제사(핀테크) 서버**입니다. 실제 카드사·핀테크 연동 없이 결제 흐름을 테스트할 수 있습니다.
- 가짜 통장을 만들고, 입금하고, 결제를 만들어 승인·거절·취소하면서 그 결과를 우리 서버로 전송합니다.
- 우리 서버 연동은 **로컬 서버끼리의 호출**입니다. 실제 PG·카드사 같은 외부 서비스 API는 호출하지 않습니다.

### 사용 기술
- Java 25, Spring Boot 4.2.0 (Web MVC, Data JPA, Validation)
- MySQL 8.4 (Docker), Hibernate `ddl-auto: validate`
- Spring `RestClient` (우리 서버 호출), Lombok
- JUnit 5, Mockito, `MockRestServiceServer`
- 정적 HTML 웹 콘솔 (`static/index.html`)

### 전체 흐름

```
[클라이언트/테스트]                 [Mock Pay :8081]                      [우리 서버 :8080]
  M1 통장 만들기  ─────────────▶  mock_account
  M8 통장 조회   ─────────────▶  mock_account (조회만)
  M7 입금        ─────────────▶  mock_account + mock_ledger
  M2 결제 만들기  ─────────────▶  mock_payment (PENDING)
  M3 승인        ─────────────▶  잔액 확인 → X1 전송 ─────────────▶  POST /api/external/payments
                                   ├ 2xx  : APPROVED (잔액 차감, 원장 기록)
                                   ├ 4xx/5xx : FAILED
                                   ├ 타임아웃 : FAILED + 망취소 X2 1회 ───▶  POST /api/external/payments/{txId}/cancel
                                   └ 잔액 부족 : REJECTED (X1 전송 안 함)
  M4 거절        ─────────────▶  PENDING → REJECTED (MANUAL)
  M5 취소        ─────────────▶  X2 전송 ─────────────────────────▶  POST /api/external/payments/{txId}/cancel
                                   ├ 2xx  : CANCELED (환불, REFUND 원장)
                                   └ 실패 : APPROVED 유지 + 502
  M6 결제 내역    ─────────────▶  기간별 페이지 조회
```

결제 상태 전이

```
PENDING ──approve(2xx)──▶ APPROVED ──cancel(M5, X2 2xx)──▶ CANCELED
   ├──reject(M4 / 잔액 부족)──▶ REJECTED
   └──approve(X1 실패)────────▶ FAILED   (타임아웃이면 망취소 X2를 1회 보냄)
```

`PENDING`이 아닌 결제를 승인·거절하거나, `APPROVED`가 아닌 결제를 취소하면 X1/X2를 보내지 않고 409입니다.

### 패키지 구조 요약

```
src/main/java/com/kdt/mock_pay
├── Account
│   ├── Controller    AccountController       # M1 통장 만들기, M8 통장 조회, M7 입금
│   ├── Service       AccountService          # 통장 생성·조회·입금, FintechUseNumGenerator
│   ├── Repository    AccountRepository, LedgerRepository
│   ├── Entity        Account, Ledger         # 통장, 잔액 변동 원장(DEPOSIT/PAYMENT/REFUND)
│   └── dto
├── Payment
│   ├── Controller    PaymentController       # M2 만들기, M3 승인, M4 거절, M5 취소, M6 내역
│   ├── Service       PaymentService          # 승인·취소 흐름, TransactionIdGenerator
│   ├── Repository    PaymentRepository       # 행 잠금(FOR UPDATE), 결제 내역 조회
│   ├── Entity        Payment, Delivery       # 결제(상태 전이 규칙), 우리 서버 호출 기록
│   └── dto
├── Client            MerchantClient          # X1·X2 전송 (우리 서버 호출)
│                     MerchantProperties, RestClientConfig, dto(MerchantResponse, ApprovedPaymentPayload)
├── Stub              StubMerchantController  # stub 프로필 전용 가짜 우리 서버 (X1·X2 흉내)
├── global
│   ├── Config        ClockConfig             # Asia/Seoul Clock 빈
│   ├── Error         ErrorCode, BusinessException, ErrorResponse, GlobalExceptionHandler
│   └── Util          DateTimes, PageResponse
└── httpTest          *.http                  # IntelliJ HTTP Client 테스트 요청 모음
src/main/resources    application.yml, static/index.html (웹 콘솔)
DB/schema.sql         테이블 DDL
```

## 2. 실행 시 필요한 설정

### 2.1 환경 변수

`.env.example`을 복사해 프로젝트 루트에 `.env`를 만듭니다. (`.env`는 커밋하지 않습니다)

| 변수 | 설명 | 예시 값 |
|:---|:---|:---|
| `DB_PORT` | mock-pay 전용 MySQL 포트 (우리 서버 DB와 별개) | `3308` |
| `DB_USERNAME` / `DB_PASSWORD` | DB 계정. root가 아닌 계정을 쓰려면 MySQL에 직접 만들어야 함 | `kdt` / `kdtpass` |
| `PAYMENT_API_KEY` | X1·X2 호출 시 `X-API-KEY` 헤더로 보내는 키. **우리 서버 `payment.api-key`와 같아야 함** | `your_payment_api_key` |
| `MERCHANT_BASE_URL` | 우리 서버 주소. stub으로 테스트할 때는 자기 자신(`8081`) | `http://localhost:8080` |

- 두 서버의 API 키가 다르면 X1·X2가 401 `INVALID_API_KEY`로 거절됩니다.

### 2.2 DB 실행

```bash
docker compose up -d
```

- `docker-compose.yml`이 `./db`를 마운트하므로 폴더 이름(`DB`/`db`)이 대소문자까지 일치해야 합니다. Linux·macOS에서는 폴더명을 `db`로 맞춰 주세요.
- mock-pay는 자체 MySQL(Docker, 3308)을 쓰고 우리 서버 DB와 공유하지 않습니다.

### 2.3 테이블

`DB/schema.sql` (컨테이너 최초 생성 시 자동 실행)

| 테이블 | 엔티티 | 설명 |
|:---|:---|:---|
| `mock_account` | `Account` | 가짜 통장. 핀테크이용번호(24자리, UNIQUE), 잔액, 상태(`ACTIVE`/`CLOSED`) |
| `mock_payment` | `Payment` | 결제. 상태·사유·시각 컬럼이 상태별로 맞아야 하는 CHECK 제약 포함 |
| `mock_ledger` | `Ledger` | 잔액이 바뀔 때마다 한 줄. `DEPOSIT`(+) / `PAYMENT`(-) / `REFUND`(+), 거래 직후 잔액 기록 |
| `mock_delivery` | `Delivery` | 우리 서버 호출 기록. 이벤트(`APPROVE`/`CANCEL`), 트리거(`USER`/`NET_CANCEL`), 결과, HTTP 코드, 오류 유형 |

열거형: `PaymentStatus`(PENDING, APPROVED, REJECTED, FAILED, CANCELED), `RejectReason`(INSUFFICIENT_BALANCE, MANUAL), `FailureReason`(MERCHANT_TIMEOUT, MERCHANT_UNREACHABLE, MERCHANT_REJECTED, MERCHANT_ERROR), `DeliveryStatus`, `AccountStatus`, `LedgerEntryType`

### 2.4 서버 실행

```bash
./gradlew bootRun        # MacOS·Linux
.\gradlew bootRun        # Windows
```

- 서버 포트는 **8081**입니다. (우리 서버가 8080)
- 웹 콘솔: 서버 실행 후 `http://localhost:8081/`

## 3. API

기본 경로: `http://localhost:8081/mock-pay`

### 3.1 mock-pay API (클라이언트·테스트 → mock-pay)

| 번호 | 메서드 · 경로 | 정상 응답 | 오류 |
|:---:|:---|:---|:---|
| M1 | `POST /accounts` | 201, 통장 정보 | 400 `VALIDATION_ERROR` (`ownerName` 누락·30자 초과) |
| M8 | `GET /accounts/{fintechUseNum}` | 200, 통장 정보 | 400 `VALIDATION_ERROR` (숫자 24자리 아님)<br>404 `ACCOUNT_NOT_FOUND` |
| M7 | `POST /accounts/{fintechUseNum}/deposits` | 201, 입금 결과 | 400 (1원~1,000만 원 벗어남)<br>404 `ACCOUNT_NOT_FOUND` |
| M2 | `POST /accounts/{fintechUseNum}/payments` | 201, 결제 (`PENDING`) | 400 `VALIDATION_ERROR`<br>404 `ACCOUNT_NOT_FOUND` |
| M3 | `POST /payments/{transactionId}/approve` | 200, 결제 (`APPROVED`/`FAILED`/`REJECTED`) | 404 `PAYMENT_NOT_FOUND`<br>409 `INVALID_PAYMENT_STATUS` (`PENDING` 아님) |
| M4 | `POST /payments/{transactionId}/reject` | 200, 결제 (`REJECTED`) | 404 `PAYMENT_NOT_FOUND`<br>409 `INVALID_PAYMENT_STATUS` |
| M5 | `POST /payments/{transactionId}/cancel` | 200, 결제 (`CANCELED`) | 404 `PAYMENT_NOT_FOUND`<br>409 `INVALID_PAYMENT_STATUS` (`APPROVED` 아님)<br>502 `CANCEL_NOT_DELIVERED` (X2 전달 실패) |
| M6 | `GET /accounts/{fintechUseNum}/payments?from=&to=&page=&size=` | 200, 페이지 | 400 (`from > to`, 날짜 형식)<br>404 `ACCOUNT_NOT_FOUND` |

| 번호 | 요청 · 응답 |
|:---:|:---|
| M1 | 요청 `{"ownerName": "용선", "bankname": "모의은행"}` (`bankname` 선택, 기본값 `모의은행`)<br>응답 `fintechUseNum, ownerName, bankName, balance, createdAt`<br>핀테크이용번호(숫자 24자리)는 서버가 랜덤 생성 (중복 시 최대 5회 재시도) |
| M8 | 응답은 M1과 같은 `AccountResponse`<br>우리 서버가 통장 연결(L1) 때 "이 번호의 통장이 있는지" 확인하는 용도 |
| M7 | 요청 `{"amount": 50000}`<br>응답 `fintechUseNum, amount, balance, depositedAt`<br>통장 행을 잠그고(`FOR UPDATE`) 잔액을 더한 뒤 원장(`DEPOSIT`)에 기록 |
| M2 | 요청 `{"amount": 9000, "merchantName": "김밥천국", "merchantCategoryCode": "5812", "paidAt": "2026-12-03T12:30:00+09:00"}`<br>금액 1~10,000,000, 가맹점명 100자 이하, 업종코드 숫자 4자리, `paidAt`은 과거·미래 모두 허용<br>거래 ID는 `tx_yyyyMMdd_XXXXXXXX` 형식으로 생성 |
| M6 | `from`·`to`(ISO 날짜) 필수, `to` 당일 포함, 결제 시각 내림차순(같으면 ID 내림차순)<br>페이지 기본 size 20, 최대 50<br>응답 `content, page, size, totalElements, totalPages` |

### 3.2 결제 승인·거절 (M3·M4)

M3 승인 순서

1. 결제 행 잠금 조회 → `PENDING`이 아니면 X1을 보내지 않고 409
2. 통장 행 잠금 조회
3. 잔액 부족이면 X1 없이 `REJECTED (INSUFFICIENT_BALANCE)` (200)
4. 우리 서버로 X1 전송 (연결 3초 / 응답 5초, **재시도 없음**)
5. 결과 반영

| 우리 서버 응답 | 결제 상태 | 잔액 | 비고 |
|:---|:---|:---|:---|
| 2xx | `APPROVED` | 차감 | 원장 `PAYMENT`(음수) + 호출 기록 저장 |
| 4xx | `FAILED (MERCHANT_REJECTED)` | 그대로 | 우리 서버가 "처리 안 함"을 알려 준 것이라 망취소 안 함 |
| 5xx | `FAILED (MERCHANT_ERROR)` | 그대로 | 망취소 안 함 |
| 응답 시간 초과 | `FAILED (MERCHANT_TIMEOUT)` | 그대로 | 요청이 닿았는지 모르므로 **망취소 X2 1회** (트리거 `NET_CANCEL`) |
| 연결 실패 (서버 꺼짐·연결 거부·연결 시간 초과) | `FAILED (MERCHANT_UNREACHABLE)` | 그대로 | 요청이 닿지 못했으므로 **망취소를 보내지 않음** |
| (잔액 부족) | `REJECTED (INSUFFICIENT_BALANCE)` | 그대로 | X1 전송 안 함 |

M4 거절: `PENDING` → `REJECTED (MANUAL)`. 거래 ID 형식은 `tx_\d{8}_[A-Z0-9]{8}`입니다.

### 3.3 결제 취소 (M5)

1. 결제 행 잠금 조회 → `APPROVED`가 아니면 X2를 보내지 않고 409, 없는 거래 ID면 404
2. 통장 행 잠금 조회 (승인과 같은 순서: 결제 → 통장)
3. 우리 서버로 X2 전송 (본문 없음, 재시도 없음)
4. 결과 반영

| 우리 서버 응답 | 결과 |
|:---|:---|
| 2xx (`CANCELED` · `DUPLICATE` · `NOT_RECORDED`) | `CANCELED`, 잔액 환불, 원장 `REFUND`(양수), 호출 기록(트리거 `USER`) |
| 4xx · 5xx · 타임아웃 | 결제·잔액은 `APPROVED` 그대로, 호출 기록만 남기고 502 `CANCEL_NOT_DELIVERED` |

### 3.4 우리 서버로 보내는 요청 (mock-pay → 우리 서버, `X-API-KEY`)

| 번호 | 메서드 · 경로 | 설명 |
|:---:|:---|:---|
| X1 | `POST {MERCHANT_BASE_URL}/api/external/payments` | 결제 승인 전송 |
| X2 | `POST {MERCHANT_BASE_URL}/api/external/payments/{transactionId}/cancel` | 결제 취소 전송 (본문·Content-Type 없음) |

X1 본문: `transactionId`, `fintechUseNum`, `amount`, `merchantName`, `merchantCategoryCode`, `paidAt`(결제 시각, **승인 시각 아님**, `+09:00` 포함)

- 응답의 `result`(2xx) 또는 `code`(4xx·5xx)를 `mock_delivery.result`에 저장합니다.
- 연결 3초 / 응답 5초, 재시도 없음.
- 연결 단계에서 실패하면(연결 거부, 주소 못 찾음, 연결 시간 초과) `MERCHANT_UNREACHABLE`, 연결 뒤 응답 시간 초과 등 원인을 알 수 없는 입출력 오류는 `MERCHANT_TIMEOUT`으로 처리합니다. 후자만 망취소 대상입니다.
- X2 호출 시점: M5 취소(트리거 `USER`, 성공해야 환불), X1 타임아웃 직후 망취소(트리거 `NET_CANCEL`, 1회만).

### 3.5 오류 응답 형식

모든 오류는 `GlobalExceptionHandler`가 같은 형식으로 내려줍니다.

```json
{
  "code": "VALIDATION_ERROR",
  "message": "입력값을 확인해 주세요.",
  "fieldErrors": { "amount": "결제 금액은 1원 이상이어야 합니다." }
}
```

| code | HTTP | 발생 상황 |
|:---|:---:|:---|
| `VALIDATION_ERROR` | 400 | 본문·경로·쿼리 검증 실패, JSON 문법 오류, 파라미터 타입 오류, 필수 파라미터 누락, `from > to` |
| `NOT_FOUND` | 404 | 없는 URL |
| `ACCOUNT_NOT_FOUND` | 404 | 없는 핀테크이용번호 |
| `PAYMENT_NOT_FOUND` | 404 | 없는 거래 ID |
| `METHOD_NOT_ALLOWED` | 405 | 지원하지 않는 HTTP 메서드 |
| `INVALID_PAYMENT_STATUS` | 409 | 현재 상태에서 처리할 수 없는 요청 (이미 승인된 결제 재승인, `APPROVED`가 아닌 결제 취소) |
| `CANCEL_NOT_DELIVERED` | 502 | 취소(X2) 전달 실패 (M5). 결제는 `APPROVED` 유지 |
| `INTERNAL_SERVER_ERROR` | 500 | 처리하지 못한 예외 (고정 문구만 응답) |

## 4. 검증

### 4.1 테스트 실행

```bash
./gradlew test               # 단위·컨트롤러 테스트 80개. DB·Docker 불필요    (MacOS·Linux)
./gradlew integrationTest    # DB 통합 테스트 15개. Docker 필요 (MySQL 컨테이너를 테스트가 직접 띄움)
.\gradlew test               # Windows
.\gradlew integrationTest
```

| 명령 | 포함 | 필요한 것 |
|:---|:---|:---|
| `./gradlew test` (`build`에도 포함) | 아래 단위·컨트롤러 테스트 80개 | 없음 (DB·Docker·`.env` 불필요) |
| `./gradlew integrationTest` | `@Tag("integration")` 테스트 15개 | Docker 실행. 로컬 MySQL(3308)·`.env`는 불필요 |

- 통합 테스트는 `mysql:8.4` 컨테이너를 테스트가 직접 띄우고 실제 `DB/schema.sql`(CHECK·UNIQUE 제약 포함)을 적용합니다. 개발용 DB는 건드리지 않습니다. 첫 실행은 이미지를 받느라 오래 걸릴 수 있습니다.
- 우리 서버 호출(`MerchantClient`)만 가짜이고, 서비스·리포지토리·SQL·트랜잭션은 실제입니다.
- 결과 리포트: `build/reports/tests/test/index.html` (통합 테스트는 `build/reports/tests/integrationTest/index.html`)

단위·컨트롤러 테스트 (DB 없음, 80개)

| 테스트 | 종류 | 개수 | 확인 내용 |
|:---|:---|:---:|:---|
| `PaymentTest` | 단위 | 9 | 상태 전이 규칙. 허용되지 않는 전이는 409 `INVALID_PAYMENT_STATUS` |
| `AccountTest` | 단위 | 6 | 입금·출금, 0원 이하 입금 거부, 잔액 초과 출금 거부, `canPay` 경계값 |
| `AccountServiceTest` | 단위 | 2 | M8: 있는 번호는 번호·예금주·은행·잔액 반환 / 없는 번호는 404 `ACCOUNT_NOT_FOUND` |
| `MerchantResponseTest` | 단위 | 6 | HTTP 코드 → 성공 / `MERCHANT_REJECTED` / `MERCHANT_ERROR` / `MERCHANT_TIMEOUT` / `MERCHANT_UNREACHABLE` 분류 |
| `MerchantClientTest` | `MockRestServiceServer` | 8 | X1·X2 요청 형식(메서드, 경로, `X-API-KEY`, JSON 본문, X2는 본문 없음), 4xx·5xx 처리, 연결 거부·연결 시간 초과·주소 못 찾음은 `UNREACHABLE`, 응답 시간 초과·원인 불명 오류는 `TIMEOUT` |
| `PaymentServiceTest` | 단위 (Mockito) | 25 | 결제 만들기·거절·승인·취소·내역 조회 서비스 규칙 (4.2 참고) |
| `AccountControllerTest` | `@WebMvcTest` | 12 | M1·M7·M8 입력 검증(400 + `fieldErrors`), 24자리 번호 형식, JSON 문법 오류·잘못된 Content-Type, 404·405·500 오류 응답 형식 |
| `PaymentControllerTest` | `@WebMvcTest` | 12 | M2 필드별 검증, 거래 ID 형식, 409·404·502 매핑, M6 날짜 누락·형식 오류, 페이지 크기 기본 20·최대 50 |

DB 통합 테스트 (MySQL 컨테이너, 15개)

| 테스트 | 개수 | 확인 내용 |
|:---|:---:|:---|
| `MockPayApplicationTests` | 1 | 컨텍스트 로드, JPA 매핑이 실제 스키마와 일치 (`ddl-auto: validate`) |
| `PaymentHistoryIntegrationTest` | 6 | M6 `findHistory` SQL: 범위 경계(`from 00:00` 이상, `to+1일 00:00` 미만), 시각 같으면 ID 내림차순, 페이지 나누기, 다른 통장 제외, `sort` 파라미터 무시. DB 제약: 같은 결제의 `PAYMENT` 원장 중복 방지(UNIQUE) |
| `PaymentLockAndRollbackIntegrationTest` | 8 | **행 잠금**: 같은 결제 3건 동시 승인 시 X1 1회·차감 1번·나머지 409, 같은 통장의 두 결제 동시 승인 시 한 건만 승인·잔액 음수 없음, 동시 입금 8건 잔액·원장 일치<br>**롤백·커밋**: 승인 중 DB 오류 시 결제·잔액·호출 기록 전부 롤백(단, X1은 이미 나감), 취소 전달 실패 시 502지만 호출 기록은 커밋(`noRollbackFor`), 취소 성공 시 환불·원장·기록이 함께 커밋, 연결 실패는 망취소 없이 `FAILED` 커밋, 타임아웃은 호출 기록 2건 커밋 |

### 4.2 PaymentServiceTest 시나리오

서비스는 `Clock`을 주입받아 쓰므로, 테스트에서 `2026-12-03 12:00 KST`로 고정해 시각도 검증합니다.

| 기능 | 시나리오 |
|:---|:---|
| M2 만들기 | PENDING 저장, 가맹점명 앞뒤 공백 제거, `paidAt` 서울 시각 변환 / 없는 통장 404 |
| M4 거절 | PENDING → REJECTED(MANUAL) / 이미 승인된 결제 409 / 없는 거래 404 |
| M3 승인 | 2xx: APPROVED·잔액 차감·`PAYMENT` 원장(음수)·성공 기록 / X1 본문의 `paidAt`에 `+09:00` |
| | 잔액 부족: X1 전송 안 함, REJECTED(INSUFFICIENT_BALANCE) / 잔액 == 금액이면 승인(경계값) |
| | 4xx·5xx: FAILED, 잔액 그대로, 망취소 없음 |
| | 타임아웃: FAILED(MERCHANT_TIMEOUT) 후 망취소 X2 **1회**, 호출 기록 2건(`APPROVE` 실패 + `NET_CANCEL` 성공) |
| | 망취소도 실패: 예외 없이 FAILED 유지, 실패 기록 남김, 재시도 없음 |
| | 연결 실패(UNREACHABLE): FAILED(MERCHANT_UNREACHABLE), 망취소 X2 보내지 않음, 호출 기록 1건(응답 시각 없음) |
| | PENDING 아님 409 / 없는 거래 404 (X1 전송 안 함) |
| M5 취소 | 2xx: CANCELED·잔액 환불·`REFUND` 원장(양수)·성공 기록 |
| | X2 4xx·5xx·타임아웃: 502 `CANCEL_NOT_DELIVERED`, 결제는 APPROVED·잔액 그대로, 실패 기록 남김 |
| | APPROVED 아님 409 (X2 전송 안 함) / 없는 거래 404 |
| M6 내역 | `from > to` 400 / 없는 통장 404 / 조회 범위가 `[from 00:00, to+1일 00:00)` |

테스트 방식

- 서비스 테스트: 리포지토리와 `MerchantClient`를 Mockito 가짜로 바꿉니다. 잔액·상태는 실제 `Account`·`Payment` 객체에 반영되므로 결과를 값으로 확인합니다.
- `MerchantClientTest`: `MockRestServiceServer`가 우리 서버 대신 응답하므로 실제 8080 서버가 필요 없습니다. `ConnectException`, `SocketTimeoutException("Connect timed out")`, `SocketTimeoutException("Read timed out")` 등을 던져 예외 없이 `UNREACHABLE`/`TIMEOUT`으로 구분되는지 봅니다.
- 컨트롤러 테스트(`@WebMvcTest`): 서비스를 가짜로 두고 입력 검증과 오류 응답(상태 코드, `code`, `fieldErrors`)만 확인합니다. 검증에서 걸리면 서비스가 호출되지 않는지도 함께 봅니다.
- 통합 테스트: 동시 요청은 스레드를 같은 시점에 출발시켜 실제 DB 행 잠금으로 직렬화되는지 확인합니다. 아래 두 가지를 일부러 망가뜨려 테스트가 실제로 실패하는지 확인했습니다. (`findByTransactionIdForUpdate`의 `@Lock` 제거 → 동시 승인 테스트 실패, `cancel`의 `noRollbackFor` 제거 → 호출 기록 커밋 테스트 실패)
- 통합 테스트가 다루지 않는 것: 서버를 실제로 띄운 전체 HTTP 흐름과 우리 서버와의 실제 연동은 4.3의 stub이나 `merchant-integration.http`로 확인합니다.

### 4.3 가짜 우리 서버(stub)로 확인

우리 서버 없이 X1·X2 흐름을 확인하려면 `stub` 프로필로 실행합니다.

```bash
./gradlew bootRun --args='--spring.profiles.active=stub'
```

`MERCHANT_BASE_URL=http://localhost:8081`로 두면 자기 자신의 stub이 X1·X2를 받습니다. 가맹점명으로 응답이 달라집니다.

| 가맹점명 | stub 응답 | 결과 |
|:---|:---|:---|
| (그 외) | X1 200 `RECORDED` | APPROVED, 이후 M5 취소 시 X2 200 `CANCELED` |
| `STUB_REJECT` | X1 400 `VALIDATION_ERROR` | FAILED / MERCHANT_REJECTED |
| `STUB_ERROR` | X1 500 | FAILED / MERCHANT_ERROR |
| `STUB_TIMEOUT` | X1 6초 지연 (6초 뒤 기록함) | FAILED / MERCHANT_TIMEOUT 후 망취소 X2. X2가 5초 시점에 먼저 도착해 `NOT_RECORDED`를 받고, 우리 서버는 6초 뒤에 기록함 (늦게 도착한 X1 문제, 코드 기준 추정) |
| `STUB_CANCEL_ENDED` | X1 정상, X2 409 `CHALLENGE_ENDED` | APPROVED 후 M5 취소 시 502 `CANCEL_NOT_DELIVERED` |
| `STUB_CANCEL_ERROR` | X1 정상, X2 500 | APPROVED 후 M5 취소 시 502 `CANCEL_NOT_DELIVERED` |

- stub도 `X-API-KEY`를 검사하며, 틀리면 401 `INVALID_API_KEY`를 응답합니다.
- X2는 이미 취소한 거래에 `DUPLICATE`, 모르는 거래에 `NOT_RECORDED`를 응답합니다. 기억하는 거래 정보는 서버를 재시작하면 초기화됩니다.

### 4.4 우리 서버와 함께 확인

`src/main/java/com/kdt/mock_pay/httpTest/*.http`를 IntelliJ에서 실행합니다. (통장 생성 → 입금 → 결제 → 승인 순서로 변수가 이어집니다)

| 파일 | 용도 |
|:---|:---|
| `mock-pay.http`, `mockpay.http`, `mockpayTest.http` | M1~M8 기본 API 호출 |
| `check.http` | 공통 오류 응답 확인 (404 / 400 / 405 / 500) |
| `integration.http` | 우리 서버와 연결됐는지 빠른 확인, X1 직접 호출로 원인 확인 |
| `merchant-integration.http` | 우리 서버(8080)와의 전체 연동 시나리오 (웹 제외) |

`merchant-integration.http` 구성: [A] 우리 서버 dev 로그인 → [B] 통장 만들기·입금·L1 통장 연결 → [C] 정상 흐름(승인 → 지출 확인 → 취소) → [D] 직접 거절·잔액 부족 → [E] 우리 서버가 X1을 거절하는 경우 → [F] API 키·검증 오류 → [G] 입력 오류

- 파일 상단 변수 `@apiKey`, `@testUserId`는 본인 환경 값으로 바꿔 사용합니다.
- 우리 서버 DB에 테스트 유저가 있어야 하고, 통장 연결·방 참여 이력이 없는 유저여야 합니다.
- 진행 중인 방이 필요해서 [B6] 이후 수동 SQL(방 상태·기간 변경)이 한 번 필요합니다.
- 우리 서버에서 결제를 받으려면 먼저 해당 통장을 L1로 연결해야 합니다. 연결 전 X1은 `IGNORED_NOT_LINKED`로 무시됩니다. (mock-pay 쪽은 APPROVED)
- 카카오 로그인은 외부 API(카카오 서버)입니다. 키가 `dummy`이면 카카오 로그인·탈퇴 시 연동 해제는 실패하므로, 우리 서버를 `local` 프로필로 띄우고 `POST /api/dev/login`(`{"userId": N}`)으로 로그인합니다. 결제 연동 테스트와는 무관합니다.

### 4.5 웹 콘솔

`http://localhost:8081/`에서 API를 화면으로 테스트할 수 있습니다. mock-pay 자신의 API(`/mock-pay/...`)만 호출하며, 우리 서버에는 서버끼리(X1·X2) 호출됩니다.

- ① 통장 만들기·입금 / 통장 번호 직접 추가 / 번호 복사
- ② 결제 만들기(금액·업종·가맹점명·결제 시각), "만들고 바로 승인"
- ③ 결제 내역 조회(기간·페이지), 행별 승인·거절·취소 버튼, 거래 ID 직접 처리
- 하단에 요청·응답 기록 표시

## 5. 담당 작업 상세

### 5.1 구현 현황

✅ 완료 · ⬜ 미완료

| 번호 | 기능 | 상태 |
|:---:|:---|:---:|
| M1 | 통장 만들기 | ✅ |
| M8 | 통장 조회 (추가) | ✅ |
| M7 | 입금 | ✅ |
| M2 | 결제 만들기 | ✅ |
| M3 | 결제 승인 (X1 전송) | ✅ |
| M4 | 결제 거절 | ✅ |
| M5 | 결제 취소 (X2 전송, 추가) | ✅ |
| M6 | 결제 내역 | ✅ |
| - | 타임아웃 망취소 (X2 1회, `NET_CANCEL`) (추가) | ✅ |
| - | 공통 오류 처리, 원장·호출 기록 저장 | ✅ |
| - | stub 프로필 (X1·X2 흉내), 웹 콘솔, `.http` 모음 (추가) | ✅ |
| - | 연결 실패(`MERCHANT_UNREACHABLE`)는 망취소 생략 (추가) | ✅ |
| - | 자동 테스트: 단위·컨트롤러 80개 (DB 불필요) (추가) | ✅ |
| - | DB 통합 테스트 15개 (행 잠금, 롤백·커밋, `findHistory` SQL) (추가) | ✅ |
| - | `AccountService` 트랜잭션을 Spring 것으로 통일, 조회에 `readOnly` (수정) | ✅ |
| - | `./gradlew build`가 DB 없이 통과하도록 테스트 분리 (수정) | ✅ |

### 5.2 결제 승인 흐름 (M3)

```java
@Transactional
public PaymentResponse approve(String transactionId) {
    Payment payment = paymentRepository.findByTransactionIdForUpdate(transactionId)...;   // 1. 결제 행 잠금
    if (!payment.isPending()) throw new BusinessException(ErrorCode.INVALID_PAYMENT_STATUS);
    Account account = accountRepository.findByIdForUpdate(...)...;                          // 2. 통장 행 잠금
    if (!account.canPay(payment.getAmount())) { payment.reject(INSUFFICIENT_BALANCE, ...); return ...; }   // 3. 잔액 부족
    MerchantResponse response = merchantClient.sendApproved(ApprovedPaymentPayload.from(payment));          // 4. X1
    if (response.isSuccess()) applyApproved(...); else applyFailed(...);                    // 5. 결과 반영
    return PaymentResponse.from(payment);
}
```

- 메서드 전체가 **한 트랜잭션**입니다. 우리 서버 응답을 기다리는 동안에도 결제·통장 행 잠금이 유지되어, 같은 결제를 동시에 승인해도 한 번만 처리됩니다.
- 잔액 부족은 우리 서버를 호출하지 않으므로 X1을 보내지 않습니다.
- 2xx일 때만 잔액을 차감합니다. 4xx·5xx·타임아웃이면 잔액은 그대로입니다.

### 5.3 타임아웃 망취소 (`applyFailed` / `netCancel`)

- 타임아웃은 "우리 서버가 받았는지 못 받았는지 모르는" 상태입니다. mock-pay는 `FAILED`로 처리했는데 우리 서버만 기록을 남기면 양쪽이 어긋나므로, 취소(X2)를 **1회** 보내 기록을 지웁니다.
- 4xx·5xx는 우리 서버가 "처리 안 함"을 알려 준 것이므로 망취소를 보내지 않습니다.
- 우리 서버가 `NOT_RECORDED`(받은 적 없음)로 응답해도 성공으로 봅니다.
- 망취소까지 실패하면 호출 기록(`NET_CANCEL`, 실패)과 경고 로그를 남기고, 사람이 확인하도록 둡니다. 재시도는 하지 않습니다.

### 5.4 결제 취소 (M5, `noRollbackFor`)

```java
@Transactional(noRollbackFor = BusinessException.class)
public PaymentResponse cancel(String transactionId) { ... }
```

- 예외가 나면 스프링은 기본적으로 트랜잭션을 롤백하는데, 그러면 실패한 호출 기록(`mock_delivery`)까지 사라집니다. 502를 던지더라도 기록은 남기려고 `BusinessException`은 롤백하지 않게 했습니다. 이 경로에서는 결제·통장이 바뀌지 않으므로 안전합니다.
- 환불은 **우리 서버가 취소를 받아 준 뒤에만** 합니다. 그래서 취소가 전달되지 않으면 결제는 `APPROVED`로 유지됩니다.

### 5.5 우리 서버 호출 (`MerchantClient` / `MerchantResponse` / `RestClientConfig`)

```
2xx       → failureReason = null          (성공)
4xx       → MERCHANT_REJECTED             (우리 서버가 거절)
그 외     → MERCHANT_ERROR                (5xx 등)
timeout() → httpCode = null, MERCHANT_TIMEOUT       (연결 뒤 응답 시간 초과 등, 닿았는지 모름)
unreachable() → httpCode = null, MERCHANT_UNREACHABLE (연결 실패, 요청이 닿지 못함)
```

- 호출은 `exchange`로 하므로 **4xx·5xx여도 예외가 나지 않고** 응답이 그대로 돌아옵니다. 결과 판단은 `MerchantResponse`가 맡습니다.
- 연결 실패·읽기 시간 초과(`ResourceAccessException`)는 원인 예외를 따라가 구분합니다. 연결 거부·주소 못 찾음·경로 없음·연결 시간 초과는 `MERCHANT_UNREACHABLE`(요청이 닿지 못함, 망취소 불필요), 그 외(읽기 시간 초과 등)는 `MERCHANT_TIMEOUT`(닿았는지 모름, 망취소)입니다.
- `RestClientConfig`가 모든 요청에 `X-API-KEY`를 자동으로 붙이고, 타임아웃(연결 3초 / 응답 5초)은 `application.yml`의 `mock-pay.merchant.*` 값을 씁니다.
- 로그에 `→ POST ... | body: ...`가 찍혀 무엇을 보냈는지 바로 확인할 수 있습니다. (API 키는 찍지 않음)

### 5.6 X1 요청 시각 (`ApprovedPaymentPayload`)

- `paidAt`은 **승인 시각이 아니라 결제 시각**입니다.
- DB에는 시간대 없는 `LocalDateTime`으로 저장하지만, 우리 서버가 `OffsetDateTime`으로 받기 때문에 보낼 때 `+09:00`을 붙입니다. 오프셋이 없으면 우리 서버가 400으로 거절해 모든 승인이 `FAILED`가 됩니다. (`integration.http`의 "오프셋 없이 X1 직접 호출" 참고)

### 5.7 상태 전이 규칙 (`Payment` 엔티티)

- `PENDING`에서만 승인·실패·거절, `APPROVED`에서만 취소할 수 있습니다.
- 규칙을 서비스가 아니라 **엔티티 메서드 안**(`requireStatus`)에 두어, 어디서 호출하든 잘못된 전이는 409가 됩니다.

### 5.8 동시성: 행 잠금 (`PaymentRepository`)

- `@Lock(PESSIMISTIC_WRITE)`로 `SELECT ... FOR UPDATE`를 실행해, 같은 결제의 승인·거절·취소가 동시에 실행되지 않게 합니다.
- 결제와 통장을 항상 **결제 → 통장 순서**로 잠급니다. 승인과 취소가 순서를 다르게 잠그면 데드락이 나기 때문입니다.
- 잔액이 바뀌는 입금(M7)도 통장 행을 잠급니다.

### 5.9 결제 내역 조회 (`findHistory`, M6)

- `to`를 "당일 끝"이 아니라 "(to + 1일) 0시 미만"으로 바꿔서 하루 전체가 포함되게 합니다. (`paidAt >= from 00:00 and paidAt < to+1일 00:00`)
- 클라이언트가 `sort` 파라미터를 보내도 무시하고 쿼리의 정렬(`paidAt desc, id desc`)만 쓰도록 page·size만 남깁니다.

### 5.10 ID 생성 (`FintechUseNumGenerator` / `TransactionIdGenerator`)

- 24자리 난수 핀테크이용번호가 겹치면 다시 뽑고, 5번 모두 겹치면 500입니다. 겹칠 확률은 거의 없습니다.
- 거래 ID(`tx_yyyyMMdd_XXXXXXXX`)도 같은 방식으로 만들고 `existsByTransactionId`로 중복을 확인합니다.

### 5.11 오류 처리 (`GlobalExceptionHandler`)

- 서비스는 `throw new BusinessException(ErrorCode.XXX)`만 하면 되고, HTTP 상태와 응답 형식은 `ErrorCode` 한 곳에서 정합니다.
- 검증 실패는 `fieldErrors`에 `{필드명: 메시지}`를 담아 400으로 응답합니다.
- 처리하지 못한 예외는 내부 내용을 노출하지 않고 고정 문구의 500만 응답합니다.

### 5.12 가짜 우리 서버 (`StubMerchantController`)

- `@Profile("stub")`로 stub 프로필일 때만 등록됩니다.
- 가맹점명(`STUB_REJECT`, `STUB_ERROR`, `STUB_TIMEOUT`, `STUB_CANCEL_*`)으로 우리 서버의 성공·실패·지연 응답을 흉내 냅니다.
- 실제 우리 서버와 같은 주소(`/api/external/payments`)를 쓰므로, `MERCHANT_BASE_URL`만 바꾸면 stub과 진짜 서버를 오갈 수 있습니다.

### 5.13 이번에 추가·변경한 내용

| 구분 | 내용 |
|:---|:---|
| 추가 | **M8 통장 조회** `GET /accounts/{fintechUseNum}`: 우리 서버가 통장 연결 때 번호의 통장이 있는지 확인. 없으면 404 `ACCOUNT_NOT_FOUND` |
| 추가 | **M5 결제 취소**와 **X2 전송**: 성공 시 환불 + `REFUND` 원장, 실패 시 502 `CANCEL_NOT_DELIVERED`로 `APPROVED` 유지 |
| 추가 | **타임아웃 망취소**: X1 타임아웃 시 X2를 1회 전송 (`NET_CANCEL`) |
| 추가 | **stub 프로필**: X1·X2를 모두 흉내 내고 API 키도 검사 |
| 추가 | **웹 콘솔** `static/index.html` |
| 추가 | 우리 서버 연동 시나리오 `merchant-integration.http` |
| 추가 | **자동 테스트 80개** (엔티티·응답 분류·우리 서버 호출·통장 조회·결제 서비스·컨트롤러 검증) |
| 추가 | **DB 통합 테스트 15개** (Testcontainers MySQL): 행 잠금, 트랜잭션 롤백·커밋, `findHistory` SQL, DB 제약. `./gradlew integrationTest` |
| 변경 | **연결 실패 구분**: 우리 서버가 꺼져 있거나 연결이 안 되면 `MERCHANT_UNREACHABLE`로 처리하고 망취소(X2)를 보내지 않음. 응답 시간 초과만 망취소 |
| 변경 | `MerchantResponse.hasResponse()` 추가. 응답을 못 받은 호출(타임아웃·연결 실패)은 호출 기록의 응답 시각을 비움 |
| 변경 | `AccountService`의 `@Transactional`을 Spring 것으로 통일, `find`(M8)에 `readOnly = true` |
| 변경 | `./gradlew test`는 DB 없는 테스트만, DB가 필요한 테스트(`@Tag("integration")`)는 `integrationTest`로 분리. `build`가 DB·Docker 없이 통과 |
| 변경 | 우리 서버 연동을 "외부 서비스 호출"이 아닌 "로컬 서버끼리의 호출"로 문서 정정 |

### 5.14 협업 내용

| 상대 파트 | 내용 |
|:---|:---|
| 결제 연동 (payment) | X1·X2 요청 형식 맞춤: 결제 시각 필드 `paidAt`(`+09:00` 포함), X2 경로 `/{transactionId}/cancel`(본문 없음), `X-API-KEY` 공유. 통장 연결(L1)에 쓰는 M8 제공 |
| 우리 서버 응답 해석 | X1 `result`(`RECORDED`·`DUPLICATE`·`IGNORED_*`)와 X2 `result`(`CANCELED`·`DUPLICATE`·`NOT_RECORDED`)는 2xx면 성공으로 보고, 4xx·5xx는 `code`를 호출 기록에 저장 |

## 6. 남은 것 · 알려진 한계

| 항목 | 내용 |
|:---|:---|
| 전체 HTTP 통합 테스트 | 서버를 실제로 띄워 컨트롤러부터 DB까지 한 번에 거치는 테스트는 없음 (컨트롤러는 가짜 서비스, 서비스·DB는 따로 검증). 우리 서버와의 실제 연동은 4.3 stub, `merchant-integration.http`로 수동 확인 |
| 외부 호출이 트랜잭션 안에 있음 | 승인·취소가 우리 서버 응답을 기다리는 동안 DB 잠금을 유지함. X1 성공 후 DB 반영이 실패하면 롤백되지만 우리 서버 기록은 남음 (통합 테스트로 재현됨, `TROUBLESHOOTING.md` 5·6번) |
| 망취소 실패 | 재시도하지 않고 경고 로그와 호출 기록만 남김 → 수동 확인 필요 |
| 늦게 도착한 X1 | `STUB_TIMEOUT`처럼 X2가 X1보다 먼저 도착하면 우리 서버에 기록이 남을 수 있음 (코드 기준 추정) |
