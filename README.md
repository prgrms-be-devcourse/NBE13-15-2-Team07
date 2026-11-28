# Mock Pay (모의 결제 서버)

> 2026년 프로그래머스 2차 프로젝트 07팀 (NBE13-15-2-Team07)

우리 서버(가계부/가맹점 서버)에 **결제 이벤트를 보내 주는 가짜 결제사(핀테크) 서버**입니다.
가짜 통장을 만들고, 입금하고, 결제를 만들어 승인·거절하면서 그 결과를 우리 서버로 전송(X1)합니다.
우리 서버 입장에서는 실제 카드사·핀테크 연동 없이 결제 흐름을 테스트할 수 있습니다.

---

## 1. 기술 스택

| 구분 | 내용 |
|---|---|
| 언어 / 런타임 | Java 25 |
| 프레임워크 | Spring Boot 4.2.0 (WebMVC, Data JPA, Validation) |
| 빌드 | Gradle (wrapper 포함) |
| DB | MySQL 8.4 (Docker), Hibernate `ddl-auto: validate` |
| 기타 | Lombok, Spring `RestClient`(외부 호출) |
| 시간대 | Asia/Seoul (`Clock` 빈으로 통일) |

---

## 2. 전체 흐름

```
[클라이언트/테스트]                 [Mock Pay :8081]                      [우리 서버 :8080]
  M1 통장 만들기  ─────────────▶  mock_account
  M7 입금        ─────────────▶  mock_account + mock_ledger
  M2 결제 만들기  ─────────────▶  mock_payment (PENDING)
  M3 승인        ─────────────▶  잔액 확인 → X1 전송 ─────────────▶  POST /api/external/payments
                                   ├ 2xx  : APPROVED (잔액 차감, 원장 기록)
                                   ├ 4xx/5xx/타임아웃 : FAILED
                                   └ 잔액 부족 : REJECTED (X1 전송 안 함)
  M4 거절        ─────────────▶  PENDING → REJECTED (MANUAL)
  M6 결제 내역    ─────────────▶  기간별 페이지 조회
```

결제 상태 전이

```
PENDING ──approve(2xx)──▶ APPROVED ──cancel(M5, X2 2xx)──▶ CANCELED
   ├──reject(M4 / 잔액 부족)──▶ REJECTED
   └──approve(X1 실패)────────▶ FAILED
```

---

## 3. 기능 / API

기본 경로: `http://localhost:8081/mock-pay`

| ID | 기능 | Method / Path | 성공 응답 | 상태 |
|---|---|---|---|---|
| M1 | 통장 만들기 | `POST /accounts` | 201 | 구현 |
| M7 | 입금 | `POST /accounts/{fintechUseNum}/deposits` | 201 | 구현 |
| M2 | 결제 만들기 | `POST /accounts/{fintechUseNum}/payments` | 201 | 구현 |
| M3 | 결제 승인 | `POST /payments/{transactionId}/approve` | 200 | 구현 |
| M4 | 결제 거절 | `POST /payments/{transactionId}/reject` | 200 | 구현 |
| M6 | 결제 내역 | `GET /accounts/{fintechUseNum}/payments?from=&to=&page=&size=` | 200 | 구현 |
| M5 | 결제 취소 (X2 전달) | - | - | **미구현** |

### M1 통장 만들기
- 요청: `{ "ownerName": "용선", "bankname": "모의은행(선택)" }`
- `ownerName` 필수(30자 이하), `bankname` 선택(기본값 `모의은행`)
- 핀테크이용번호(숫자 24자리)를 서버가 랜덤 생성 (중복 시 최대 5회 재시도)
- 응답: `fintechUseNum, ownerName, bankName, balance, createdAt`

### M7 입금
- 요청: `{ "amount": 50000 }` (1원 ~ 1,000만 원)
- 통장 행을 잠그고(`FOR UPDATE`) 잔액을 더한 뒤 원장(`DEPOSIT`)에 기록
- 응답: `fintechUseNum, amount, balance, depositedAt`

### M2 결제 만들기
- 요청: `{ "amount": 9000, "merchantName": "김밥천국", "merchantCategoryCode": "5812", "paidAt": "2026-12-03T12:30:00+09:00" }`
- 금액 1 ~ 10,000,000, 가맹점명 100자 이하, 업종코드 숫자 4자리, `paidAt`은 과거·미래 모두 허용
- 항상 `PENDING`으로 시작, 거래 ID는 `tx_yyyyMMdd_XXXXXXXX` 형식으로 생성

### M3 결제 승인
1. 결제 행 잠금 조회 → `PENDING`이 아니면 X1을 보내지 않고 **409**
2. 통장 행 잠금 조회
3. 잔액 부족이면 X1 없이 `REJECTED (INSUFFICIENT_BALANCE)` (200)
4. 우리 서버로 X1 전송 (연결 3초 / 응답 5초, **재시도 없음**)
5. 결과 반영
   - 2xx → 잔액 차감, `APPROVED`, 원장(`PAYMENT`, 음수) + 호출 기록 저장
   - 4xx → `FAILED (MERCHANT_REJECTED)` / 5xx → `FAILED (MERCHANT_ERROR)` / 타임아웃 → `FAILED (MERCHANT_TIMEOUT)`
- TODO(7단계): 타임아웃 시 망취소(X2) 1회

### M4 결제 거절
- `PENDING` → `REJECTED (MANUAL)`. 다른 상태면 409, 없는 거래 ID면 404
- 거래 ID 형식: `tx_\d{8}_[A-Z0-9]{8}`

### M6 결제 내역
- `from`, `to`(ISO 날짜) 필수. `to` 당일 전체 포함, 결제 시각 내림차순(같으면 ID 내림차순)
- `from > to`이면 400
- 페이지: 기본 size 20, 최대 50. 응답은 `content, page, size, totalElements, totalPages`

---

## 4. 오류 응답 형식

모든 오류는 `GlobalExceptionHandler`가 같은 형식으로 내려줍니다.

```json
{
  "code": "VALIDATION_ERROR",
  "message": "입력값을 확인해 주세요.",
  "fieldErrors": { "amount": "결제 금액은 1원 이상이어야 합니다." }
}
```

| code | HTTP | 발생 상황 |
|---|---|---|
| `VALIDATION_ERROR` | 400 | 본문/경로/쿼리 검증 실패, JSON 문법 오류, 파라미터 타입 오류, 필수 파라미터 누락, `from > to` |
| `NOT_FOUND` | 404 | 없는 URL |
| `ACCOUNT_NOT_FOUND` | 404 | 없는 핀테크이용번호 |
| `PAYMENT_NOT_FOUND` | 404 | 없는 거래 ID |
| `METHOD_NOT_ALLOWED` | 405 | 지원하지 않는 HTTP 메서드 |
| `INVALID_PAYMENT_STATUS` | 409 | 현재 상태에서 처리할 수 없는 요청 (예: 이미 승인된 결제 재승인) |
| `CANCEL_NOT_DELIVERED` | 502 | 취소(X2) 전달 실패 (M5용, 예약) |
| `INTERNAL_SERVER_ERROR` | 500 | 처리하지 못한 예외 (고정 문구만 응답) |

---

## 5. 데이터 모델

DDL: `DB/schema.sql` (컨테이너 최초 생성 시 자동 실행)

| 테이블 | 엔티티 | 설명 |
|---|---|---|
| `mock_account` | `Account` | 가짜 통장. 핀테크이용번호(24자리, unique), 잔액, 상태(ACTIVE/CLOSED) |
| `mock_payment` | `Payment` | 결제. 상태·사유·시각 컬럼이 상태별로 맞아야 하는 CHECK 제약 포함 |
| `mock_ledger` | `Ledger` | 잔액이 바뀔 때마다 한 줄. `DEPOSIT`(+) / `PAYMENT`(-) / `REFUND`(+), 거래 직후 잔액 기록 |
| `mock_delivery` | `Delivery` | 우리 서버 호출 기록. 이벤트(`APPROVE`/`CANCEL`), 트리거(`USER`/`NET_CANCEL`), 결과, HTTP 코드, 오류 유형 |

열거형: `PaymentStatus`(PENDING, APPROVED, REJECTED, FAILED, CANCELED), `RejectReason`(INSUFFICIENT_BALANCE, MANUAL), `FailureReason`(MERCHANT_TIMEOUT, MERCHANT_REJECTED, MERCHANT_ERROR), `DeliveryStatus`, `AccountStatus`, `LedgerEntryType`

동시성: 잔액·결제 상태를 바꾸는 요청은 `PESSIMISTIC_WRITE` 행 잠금으로 직렬화합니다.

---

## 6. 프로젝트 구조

```
src/main/java/com/kdt/mock_pay
├─ MockPayApplication.java
├─ Account/        Controller · Service(FintechUseNumGenerator 포함) · Repository · Entity · dto   (M1, M7)
├─ Payment/        Controller · Service(TransactionIdGenerator 포함) · Repository · Entity · dto   (M2, M3, M4, M6)
├─ Client/         MerchantClient(X1 전송) · MerchantProperties · RestClientConfig · dto
├─ Stub/           StubMerchantController   (stub 프로필 전용 가짜 우리 서버)
├─ global/
│  ├─ Config/      ClockConfig (Asia/Seoul Clock 빈)
│  ├─ Error/       ErrorCode · BusinessException · ErrorResponse · GlobalExceptionHandler
│  └─ Util/        DateTimes · PageResponse
└─ httpTest/       *.http (IntelliJ HTTP Client 테스트 요청 모음)
```

---

## 7. 실행 방법

### 7-1. 환경 변수
`.env.example`을 복사해 프로젝트 루트에 `.env`를 만듭니다. (`.env`는 커밋하지 않습니다)

```
DB_PORT=3308
DB_USERNAME=kdt
DB_PASSWORD=kdtpass
PAYMENT_API_KEY=우리 서버 payment.api-key 와 같은 값
MERCHANT_BASE_URL=http://localhost:8080
```

### 7-2. DB 실행
```bash
docker compose up -d
```
> `docker-compose.yml`이 `./db`를 마운트하므로 폴더 이름(`DB`/`db`)이 대소문자까지 일치해야 합니다. Linux/macOS에서는 폴더명을 `db`로 맞춰 주세요.

### 7-2-1. DB 사용자
컨테이너 root 비밀번호는 `DB_PASSWORD`입니다. `DB_USERNAME`을 `root`가 아닌 값으로 쓰려면 해당 계정을 MySQL에 직접 만들어야 합니다. (기본값은 `root`)

### 7-3. 서버 실행
```bash
./gradlew bootRun            # Windows: gradlew.bat bootRun
```
서버 포트는 **8081** (우리 서버가 8080).

### 7-4. 가짜 우리 서버(stub)로 테스트
우리 서버 없이 X1 흐름을 확인하려면 `stub` 프로필로 실행하세요.
```bash
./gradlew bootRun --args='--spring.profiles.active=stub'
```
`MERCHANT_BASE_URL=http://localhost:8081`로 두면 자기 자신의 stub이 X1을 받습니다. 가맹점명으로 응답이 달라집니다.

| 가맹점명 | stub 응답 | 결과 |
|---|---|---|
| (그 외) | 200 `RECORDED` | APPROVED |
| `STUB_REJECT` | 400 `VALIDATION_ERROR` | FAILED / MERCHANT_REJECTED |
| `STUB_ERROR` | 500 | FAILED / MERCHANT_ERROR |
| `STUB_TIMEOUT` | 6초 지연 | FAILED / MERCHANT_TIMEOUT |

### 7-5. API 테스트
`src/main/java/com/kdt/mock_pay/httpTest/*.http`를 IntelliJ에서 실행합니다. (통장 생성 → 입금 → 결제 → 승인 순서로 변수가 이어집니다)

### 7-6. 빌드 / 테스트
```bash
./gradlew build
./gradlew test       # DB 연결(.env, MySQL 컨테이너)이 필요합니다
```

---

## 8. 우리 서버 연동 규격 (X1)

- `POST {MERCHANT_BASE_URL}/api/external/payments`
- 헤더: `X-API-KEY: {PAYMENT_API_KEY}`
- 본문: `transactionId, fintechUseNum, amount, merchantName, merchantCategoryCode, paidAt`(결제 시각, 승인 시각 아님)
- 응답의 `result`(2xx) 또는 `code`(4xx·5xx)를 `mock_delivery.result`에 저장

---

## 9. 진행 현황 / TODO

- [x] M1 통장 만들기, M7 입금
- [x] M2 결제 만들기, M3 승인(X1), M4 거절, M6 결제 내역
- [x] 공통 오류 처리, 원장·호출 기록 저장
- [ ] M5 결제 취소 (X2 전송, 성공 시 환불 + `REFUND` 원장, 실패 시 502 `CANCEL_NOT_DELIVERED`로 승인 상태 유지)
- [ ] 타임아웃 시 망취소(X2) 1회 (`NET_CANCEL`)
- [ ] 자동 테스트 (현재는 컨텍스트 로드 테스트만 존재)
- [ ] `AccountService`의 `@Transactional`을 Spring 것으로 통일
