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
| 기타 | Lombok, Spring `RestClient`(우리 서버 호출) |
| 웹 화면 | 정적 HTML 콘솔 (`static/index.html`, 서버 실행 후 `http://localhost:8081/`) |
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
                                   ├ 4xx/5xx : FAILED
                                   ├ 타임아웃 : FAILED + 망취소 X2 1회 ───▶  POST /api/external/payments/{txId}/cancel
                                   └ 잔액 부족 : REJECTED (X1 전송 안 함)
  M4 거절        ─────────────▶  PENDING → REJECTED (MANUAL)
  M5 취소        ─────────────▶  X2 전송 ─────────────────────────▶  POST /api/external/payments/{txId}/cancel
                                   ├ 2xx  : CANCELED (환불, REFUND 원장)
                                   └ 실패 : APPROVED 유지 + 502
  M6 결제 내역    ─────────────▶  기간별 페이지 조회
```

우리 서버 연동은 **로컬 서버끼리의 호출**입니다. 실제 PG·카드사 같은 외부 서비스 API는 호출하지 않습니다.
(우리 서버의 카카오 로그인·연동 해제만 카카오 서버를 호출하며, 결제 연동 테스트와는 무관합니다. 아래 7-7 참고)

결제 상태 전이

```
PENDING ──approve(2xx)──▶ APPROVED ──cancel(M5, X2 2xx)──▶ CANCELED
   ├──reject(M4 / 잔액 부족)──▶ REJECTED
   └──approve(X1 실패)────────▶ FAILED   (타임아웃이면 망취소 X2를 1회 보냄)
```

`PENDING`이 아닌 결제를 승인·거절하거나, `APPROVED`가 아닌 결제를 취소하면 X1/X2를 보내지 않고 409입니다.

---

## 3. 기능 / API

기본 경로: `http://localhost:8081/mock-pay`

| ID | 기능 | Method / Path | 성공 응답 | 상태 |
|---|---|---|---|---|
| M1 | 통장 만들기 | `POST /accounts` | 201 | 구현 |
| M8 | 통장 조회 | `GET /accounts/{fintechUseNum}` | 200 (없는 번호는 404) | 구현 |
| M7 | 입금 | `POST /accounts/{fintechUseNum}/deposits` | 201 | 구현 |
| M2 | 결제 만들기 | `POST /accounts/{fintechUseNum}/payments` | 201 | 구현 |
| M3 | 결제 승인 | `POST /payments/{transactionId}/approve` | 200 | 구현 |
| M4 | 결제 거절 | `POST /payments/{transactionId}/reject` | 200 | 구현 |
| M6 | 결제 내역 | `GET /accounts/{fintechUseNum}/payments?from=&to=&page=&size=` | 200 | 구현 |
| M5 | 결제 취소 (X2 전달) | `POST /payments/{transactionId}/cancel` | 200 | 구현 |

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
- 타임아웃이면 결과를 알 수 없으므로 **망취소(X2)를 1회** 보냄 (트리거 `NET_CANCEL`, 결제는 `FAILED` 그대로, 잔액 변동 없음)
  - X2 2xx(`CANCELED` 또는 `NOT_RECORDED`) → 호출 기록만 남김
  - X2도 실패 → 우리 서버에 기록이 남았을 수 있으므로 호출 기록(실패)을 남기고 경고 로그 (수동 확인)
- 4xx/5xx는 우리 서버가 "처리 안 함"을 알려 준 것이므로 망취소를 보내지 않음

### M4 결제 거절
- `PENDING` → `REJECTED (MANUAL)`. 다른 상태면 409, 없는 거래 ID면 404
- 거래 ID 형식: `tx_\d{8}_[A-Z0-9]{8}`

### M5 결제 취소
1. 결제 행 잠금 조회 → `APPROVED`가 아니면 X2를 보내지 않고 **409**, 없는 거래 ID면 404
2. 통장 행 잠금 조회 (승인과 같은 순서: 결제 → 통장)
3. 우리 서버로 X2 전송 (본문 없음, 재시도 없음)
4. 결과 반영
   - 2xx → `CANCELED`, 잔액 환불, 원장(`REFUND`, 양수) + 호출 기록(트리거 `USER`) 저장
   - 실패(4xx/5xx/타임아웃) → 결제·잔액은 그대로 `APPROVED`, 호출 기록만 남기고 **502 `CANCEL_NOT_DELIVERED`**
- 502여도 호출 기록은 남기도록 `@Transactional(noRollbackFor = BusinessException.class)`를 사용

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
| `INVALID_PAYMENT_STATUS` | 409 | 현재 상태에서 처리할 수 없는 요청 (예: 이미 승인된 결제 재승인, `APPROVED`가 아닌 결제 취소) |
| `CANCEL_NOT_DELIVERED` | 502 | 취소(X2) 전달 실패 (M5). 결제는 `APPROVED` 유지 |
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
├─ Stub/           StubMerchantController   (stub 프로필 전용 가짜 우리 서버, X1·X2 모두 흉내)
├─ global/
│  ├─ Config/      ClockConfig (Asia/Seoul Clock 빈)
│  ├─ Error/       ErrorCode · BusinessException · ErrorResponse · GlobalExceptionHandler
│  └─ Util/        DateTimes · PageResponse
└─ httpTest/       *.http (IntelliJ HTTP Client 테스트 요청 모음)
src/main/resources
├─ application.yml
└─ static/index.html   웹 콘솔 (통장·입금·결제 만들기·승인/거절/취소·결제 내역)
DB/schema.sql          테이블 DDL
docker-compose.yml     모의 결제 전용 MySQL
.env.example           환경 변수 예시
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

### 7-3-1. 웹 콘솔
서버 실행 후 브라우저에서 `http://localhost:8081/`을 열면 API를 화면으로 테스트할 수 있습니다.

- ① 통장 만들기·입금 / 통장 번호 직접 추가 / 번호 복사
- ② 결제 만들기(금액·업종·가맹점명·결제 시각), "만들고 바로 승인"
- ③ 결제 내역 조회(기간·페이지), 행별 승인·거절·취소 버튼, 거래 ID 직접 처리
- 하단에 요청·응답 기록 표시
- 이 화면은 mock-pay 자신의 API(`/mock-pay/...`)만 호출합니다. 우리 서버에는 서버끼리(X1·X2) 호출됩니다.

### 7-4. 가짜 우리 서버(stub)로 테스트
우리 서버 없이 X1 흐름을 확인하려면 `stub` 프로필로 실행하세요.
```bash
./gradlew bootRun --args='--spring.profiles.active=stub'
```
`MERCHANT_BASE_URL=http://localhost:8081`로 두면 자기 자신의 stub이 X1을 받습니다. 가맹점명으로 응답이 달라집니다.

| 가맹점명 | stub 응답 | 결과 |
|---|---|---|
| (그 외) | X1 200 `RECORDED` | APPROVED, 이후 M5 취소 시 X2 200 `CANCELED` |
| `STUB_REJECT` | X1 400 `VALIDATION_ERROR` | FAILED / MERCHANT_REJECTED |
| `STUB_ERROR` | X1 500 | FAILED / MERCHANT_ERROR |
| `STUB_TIMEOUT` | X1 6초 지연 (6초 뒤 기록함) | FAILED / MERCHANT_TIMEOUT 후 망취소 X2. X2가 5초 시점에 먼저 도착해 `NOT_RECORDED`를 받고, 우리 서버는 6초 뒤에 기록함 (늦게 도착한 X1 문제, 코드 기준 추정) |
| `STUB_CANCEL_ENDED` | X1 정상, X2 409 `CHALLENGE_ENDED` | APPROVED 후 M5 취소 시 502 `CANCEL_NOT_DELIVERED` |
| `STUB_CANCEL_ERROR` | X1 정상, X2 500 | APPROVED 후 M5 취소 시 502 `CANCEL_NOT_DELIVERED` |

stub도 `X-API-KEY`를 검사하며(`PAYMENT_API_KEY`와 일치해야 함) 틀리면 401 `INVALID_API_KEY`를 응답합니다.
stub이 기억하는 거래 정보는 서버를 재시작하면 초기화됩니다. X2는 이미 취소한 거래에 `DUPLICATE`, 모르는 거래에 `NOT_RECORDED`를 응답합니다.

### 7-5. API 테스트
`src/main/java/com/kdt/mock_pay/httpTest/*.http`를 IntelliJ에서 실행합니다. (통장 생성 → 입금 → 결제 → 승인 순서로 변수가 이어집니다)

| 파일 | 용도 |
|---|---|
| `mock-pay.http`, `mockpay.http`, `mockpayTest.http` | M1~M7 기본 API 호출 |
| `check.http` | 공통 오류 응답 확인 (404 / 400 / 405 / 500) |
| `integration.http` | 우리 서버와 연결됐는지 빠른 확인, X1 직접 호출로 원인 확인 |
| `merchant-integration.http` | 우리 서버(8080)와의 전체 연동 시나리오 (웹 제외) |

`merchant-integration.http` 구성: [A] 우리 서버 dev 로그인 → [B] 통장 만들기·입금·L1 통장 연결 → [C] 정상 흐름(승인 → 지출 확인 → 취소) → [D] 직접 거절·잔액 부족 → [E] 우리 서버가 X1을 거절하는 경우 → [F] API 키·검증 오류 → [G] 입력 오류.
- 파일 상단 변수 `@apiKey`, `@testUserId`는 본인 환경 값으로 바꿔 사용합니다.
- 우리 서버 DB에 테스트 유저가 있어야 하고, 통장 연결·방 참여 이력이 없는 유저여야 합니다.
- 진행 중인 방이 필요해서 [B6] 이후 수동 SQL(방 상태·기간 변경)이 한 번 필요합니다.

### 7-6. 빌드 / 테스트
```bash
./gradlew build
./gradlew test       # 전체 실행. MockPayApplicationTests가 DB 연결(.env, MySQL 컨테이너)을 씁니다
```
DB 없이 돌아가는 단위 테스트만 실행하는 방법은 10장을 참고하세요.

### 7-7. 우리 서버와 함께 테스트할 때 주의
- 양쪽의 결제 API 키가 같아야 합니다. (mock-pay `PAYMENT_API_KEY` = 우리 서버 `payment.api-key`) 다르면 X1·X2가 401로 거절됩니다.
- mock-pay는 자체 MySQL(Docker, 3308)을 쓰고, 우리 서버는 자기 DB를 씁니다. 서로 DB를 공유하지 않습니다.
- 우리 서버에서 결제를 받으려면 먼저 해당 통장을 L1로 연결해야 합니다. 연결 전 X1은 `IGNORED_NOT_LINKED`로 무시됩니다. (mock-pay 쪽은 APPROVED)
- **카카오 로그인은 외부 API**(카카오 서버)입니다. 우리 서버 `.env`의 `KAKAO_CLIENT_ID`/`KAKAO_CLIENT_SECRET`/`KAKAO_ADMIN_KEY`가 `dummy`이면 서버는 뜨지만 카카오 로그인·회원 탈퇴 시 연동 해제는 실패합니다. 실제 키와 Redirect URI가 필요합니다.
- 카카오 없이 테스트하려면 우리 서버를 `local` 프로필로 띄우고 `POST /api/dev/login`(`{"userId": N}`)으로 로그인합니다.

---

## 8. 우리 서버 연동 규격 (X1)

- `POST {MERCHANT_BASE_URL}/api/external/payments`
- 헤더: `X-API-KEY: {PAYMENT_API_KEY}`
- 본문: `transactionId, fintechUseNum, amount, merchantName, merchantCategoryCode, paidAt`(결제 시각, 승인 시각 아님)
- 응답의 `result`(2xx) 또는 `code`(4xx·5xx)를 `mock_delivery.result`에 저장
- 연결 3초 / 응답 5초 타임아웃, 재시도 없음. 네트워크 오류·타임아웃은 `MERCHANT_TIMEOUT`으로 처리

### X2 승인 취소 (M5, 망취소)
- `POST {MERCHANT_BASE_URL}/api/external/payments/{transactionId}/cancel`
- 헤더: `X-API-KEY: {PAYMENT_API_KEY}`, **본문·Content-Type 없음**
- 우리 서버 응답 `result`: `CANCELED`(기록 삭제), `DUPLICATE`(이미 취소됨), `NOT_RECORDED`(기록 없음). 2xx면 모두 성공으로 봄
- 호출 시점
  - M5 취소: 트리거 `USER`, 성공해야 환불
  - X1 타임아웃 직후 망취소: 트리거 `NET_CANCEL`, 1회만 보냄
- 호출 결과는 `mock_delivery`에 이벤트 `CANCEL`로 기록

---

## 9. 핵심 코드 설명

코드 일부를 줄여서 옮겼습니다. 전체는 각 파일을 확인하세요.

### 9-1. 결제 승인 흐름 `PaymentService.approve` (M3)

승인은 **잠금 → 잔액 확인 → X1 전송 → 결과 반영** 순서입니다.

```java
@Transactional
public PaymentResponse approve(String transactionId) {
    // 1. 결제 행을 잠그고 조회. PENDING이 아니면 X1을 보내기 전에 409
    Payment payment = paymentRepository.findByTransactionIdForUpdate(transactionId)
            .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
    if (!payment.isPending()) throw new BusinessException(ErrorCode.INVALID_PAYMENT_STATUS);

    // 2. 통장 행도 잠금 (잔액 확인과 차감 사이에 다른 요청이 끼어들지 못하게)
    Account account = accountRepository.findByIdForUpdate(payment.getAccount().getId()).orElseThrow(...);

    // 3. 잔액 부족이면 X1을 보내지 않고 자동 거절
    if (!account.canPay(payment.getAmount())) {
        payment.reject(RejectReason.INSUFFICIENT_BALANCE, requestedAt);
        return PaymentResponse.from(payment);
    }

    // 4. 우리 서버로 X1 전송 → 5. 결과에 따라 APPROVED / FAILED
    MerchantResponse response = merchantClient.sendApproved(ApprovedPaymentPayload.from(payment));
    if (response.isSuccess()) applyApproved(...); else applyFailed(...);
    return PaymentResponse.from(payment);
}
```

- 이 메서드 전체가 **한 트랜잭션**입니다. 우리 서버 응답을 기다리는 동안에도 결제·통장 행 잠금이 유지되어, 같은 결제를 동시에 승인해도 한 번만 처리됩니다.
- 잔액 부족은 우리 서버를 호출하지 않으므로 **X1을 보내지 않습니다.**
- 2xx일 때만 잔액을 차감합니다. 4xx·5xx·타임아웃이면 잔액은 그대로입니다.

### 9-2. 타임아웃 망취소 `applyFailed` / `netCancel`

```java
private void applyFailed(Payment payment, MerchantResponse response, ...) {
    payment.fail(response.failureReason(), respondedAt);
    deliveryRepository.save(Delivery.failure(... DeliveryTrigger.USER ...));
    // 4xx·5xx는 우리 서버가 "처리 안 함"을 알려 준 것 → 망취소 불필요
    // 타임아웃만 결과를 모르니 되돌림
    if (response.isTimeout()) netCancel(payment);
}
```

- 타임아웃은 "우리 서버가 받았는지 못 받았는지 모르는" 상태입니다. mock-pay는 `FAILED`로 처리했는데 우리 서버만 기록을 남기면 양쪽이 어긋나므로, 취소(X2)를 **1회** 보내 기록을 지웁니다.
- 우리 서버의 응답이 `NOT_RECORDED`(받은 적 없음)여도 성공으로 봅니다.
- 망취소까지 실패하면 호출 기록(`NET_CANCEL`, 실패)과 경고 로그를 남기고, 사람이 확인하도록 둡니다. 재시도는 하지 않습니다.

### 9-3. 결제 취소 `PaymentService.cancel` (M5)

```java
@Transactional(noRollbackFor = BusinessException.class)
public PaymentResponse cancel(String transactionId) {
    Payment payment = paymentRepository.findByTransactionIdForUpdate(transactionId).orElseThrow(...);
    if (!payment.isApproved()) throw new BusinessException(ErrorCode.INVALID_PAYMENT_STATUS);
    Account account = accountRepository.findByIdForUpdate(...).orElseThrow(...);

    MerchantResponse response = merchantClient.sendCanceled(transactionId);   // X2

    if (response.isSuccess()) {                      // 성공 : 취소 + 환불 + 원장 + 호출 기록
        payment.cancel(respondedAt);
        long balanceAfter = account.deposit(payment.getAmount());
        ledgerRepository.save(Ledger.refund(payment, balanceAfter, respondedAt));
        deliveryRepository.save(Delivery.success(...));
        return PaymentResponse.from(payment);
    }
    // 실패 : 결제·잔액은 그대로, 호출 기록만 남기고 502
    deliveryRepository.save(Delivery.failure(...));
    throw new BusinessException(ErrorCode.CANCEL_NOT_DELIVERED);
}
```

- **`noRollbackFor`가 중요합니다.** 예외가 나면 스프링은 기본적으로 트랜잭션을 롤백하는데, 그러면 실패한 호출 기록(`mock_delivery`)까지 사라집니다. 502를 던지더라도 기록은 남기려고 `BusinessException`은 롤백하지 않게 했습니다. 결제·통장은 이 경로에서 바뀌지 않으므로 안전합니다.
- 환불은 **우리 서버가 취소를 받아 준 뒤에만** 합니다. 그래서 우리 서버에 취소가 전달되지 않으면 결제는 `APPROVED`로 유지됩니다.

### 9-4. 우리 서버 호출 `MerchantClient` / `MerchantResponse`

```java
// 호출 후 응답을 MerchantResponse로 정리 (재시도 없음)
private MerchantResponse execute(RestClient.RequestHeadersSpec<?> request, String api, String txId) {
    try {
        return request.exchange((req, res) -> MerchantResponse.of(res.getStatusCode().value(), readBody(res)));
    } catch (ResourceAccessException e) {        // 연결 실패·읽기 시간 초과
        return MerchantResponse.timeout();
    } catch (RestClientException e) {
        return MerchantResponse.of(500, null);
    }
}
```

```java
// MerchantResponse.of : HTTP 코드 → 실패 사유
2xx  → failureReason = null              (성공)
4xx  → MERCHANT_REJECTED                 (우리 서버가 거절)
그 외 → MERCHANT_ERROR                    (5xx 등)
timeout() → httpCode = null, MERCHANT_TIMEOUT
```

- 호출은 `exchange`로 하기 때문에 **4xx·5xx여도 예외가 나지 않고** 응답이 그대로 돌아옵니다. 결과 판단은 `MerchantResponse`가 맡습니다.
- 응답 본문의 `result`(2xx) 또는 `code`(4xx·5xx)를 `mock_delivery.result`에 저장합니다.

### 9-5. RestClient 설정 `RestClientConfig`

```java
SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
factory.setConnectTimeout(properties.connectTimeout());   // 3초
factory.setReadTimeout(properties.readTimeout());         // 5초

return RestClient.builder()
        .baseUrl(properties.baseUrl())                    // MERCHANT_BASE_URL
        .defaultHeader("X-API-KEY", properties.apiKey())  // PAYMENT_API_KEY
        .requestFactory(factory)
        .requestInterceptor(...)                          // 나가는 요청을 로그로 남김 (API 키는 안 찍음)
        .build();
```

- 모든 요청에 `X-API-KEY`가 자동으로 붙고, 타임아웃은 `application.yml`의 `mock-pay.merchant.*` 값을 씁니다.
- 로그에 `→ POST ... | body: ...`가 찍히므로 우리 서버로 무엇을 보냈는지 바로 확인할 수 있습니다.

### 9-6. X1 요청 본문 `ApprovedPaymentPayload`

```java
public record ApprovedPaymentPayload(
        String transactionId, String fintechUseNum, int amount,
        String merchantName, String merchantCategoryCode,
        String paidAt      // "+09:00"이 붙은 ISO 문자열
) {
    public static ApprovedPaymentPayload from(Payment payment) {
        return new ApprovedPaymentPayload(..., DateTimes.toOffset(payment.getPaidAt()).toString());
    }
}
```

- `paidAt`은 **승인 시각이 아니라 결제 시각**입니다.
- DB에는 시간대 없는 `LocalDateTime`으로 저장하지만, 우리 서버가 `OffsetDateTime`으로 받기 때문에 보낼 때 `+09:00`을 붙입니다. 오프셋이 없으면 우리 서버가 400으로 거절해 모든 승인이 `FAILED`가 됩니다. (`integration.http`의 "오프셋 없이 X1 직접 호출" 참고)

### 9-7. 상태 전이 규칙 `Payment` 엔티티

```java
public void approve(LocalDateTime now) { requireStatus(PaymentStatus.PENDING);  status = APPROVED; ... }
public void fail(FailureReason r, ...)  { requireStatus(PaymentStatus.PENDING);  status = FAILED;   ... }
public void reject(RejectReason r, ...) { requireStatus(PaymentStatus.PENDING);  status = REJECTED; ... }
public void cancel(LocalDateTime now)   { requireStatus(PaymentStatus.APPROVED); status = CANCELED; ... }

private void requireStatus(PaymentStatus expected) {
    if (this.status != expected) throw new BusinessException(ErrorCode.INVALID_PAYMENT_STATUS);   // 409
}
```

- 상태 변경 규칙을 서비스가 아니라 **엔티티 메서드 안**에 두었습니다. 어디서 호출하든 잘못된 상태 전이는 409가 됩니다.
- `PENDING`에서만 승인·실패·거절, `APPROVED`에서만 취소할 수 있습니다.

### 9-8. 동시성: 행 잠금 `PaymentRepository`

```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select p from Payment p where p.transactionId = :transactionId")
Optional<Payment> findByTransactionIdForUpdate(@Param("transactionId") String transactionId);
```

- `SELECT ... FOR UPDATE`로 해당 결제 행을 잠가, 같은 결제의 승인·거절·취소가 동시에 실행되지 않게 합니다.
- 결제와 통장을 항상 **결제 → 통장 순서**로 잠급니다. 승인과 취소가 순서를 다르게 잠그면 데드락이 나기 때문입니다.
- 잔액이 바뀌는 입금(M7)도 통장 행을 잠급니다.

### 9-9. 결제 내역 조회 `PaymentRepository.findHistory` (M6)

```java
@Query("""
    select p from Payment p
    where p.account = :account and p.paidAt >= :from and p.paidAt < :to
    order by p.paidAt desc, p.id desc
    """)
Page<Payment> findHistory(...);
```

```java
LocalDateTime start = from.atStartOfDay();                // from 00:00 이상
LocalDateTime end   = to.plusDays(1).atStartOfDay();      // (to + 1일) 00:00 미만 → to 당일 전체 포함
Pageable pageOnly = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());   // 정렬은 쿼리의 order by만
```

- `to`를 "당일 끝"이 아니라 "다음 날 0시 미만"으로 바꿔서 하루 전체가 포함되게 합니다.
- 클라이언트가 `sort` 파라미터를 보내도 무시하고 쿼리의 정렬만 쓰도록 page·size만 남깁니다.

### 9-10. 핀테크이용번호 생성 `FintechUseNumGenerator`

```java
for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {     // 최대 5회
    String candidate = randomDigits();                          // 숫자 24자리
    if (!accountRepository.existsByFintechUseNum(candidate)) return candidate;
}
throw new IllegalStateException("핀테크이용번호를 만들지 못했습니다.");
```

- 24자리 난수라 겹칠 확률은 거의 없지만, 겹치면 다시 뽑고 5번 모두 겹치면 500입니다.
- 거래 ID(`tx_yyyyMMdd_XXXXXXXX`)도 `TransactionIdGenerator`가 같은 방식으로 만들고 `existsByTransactionId`로 중복을 확인합니다.

### 9-11. 오류 처리 `GlobalExceptionHandler`

```java
@ExceptionHandler(BusinessException.class)
public ResponseEntity<ErrorResponse> handleBusiness(BusinessException e) {
    return toResponse(e.getErrorCode());          // ErrorCode가 정한 HTTP 상태와 문구
}
```

- 서비스는 `throw new BusinessException(ErrorCode.XXX)`만 하면 되고, HTTP 상태와 응답 형식은 `ErrorCode` 한 곳에서 정합니다.
- 검증 실패는 `fieldErrors`에 `{필드명: 메시지}`를 담아 400으로 응답합니다.
- 처리하지 못한 예외는 내부 내용을 노출하지 않고 고정 문구의 500만 응답합니다.

### 9-12. 가짜 우리 서버 `StubMerchantController`

```java
@Profile("stub")                                   // stub 프로필로 실행할 때만 등록
@RestController
@RequestMapping("/api/external/payments")
public class StubMerchantController { ... }
```

- 가맹점명(`STUB_REJECT`, `STUB_ERROR`, `STUB_TIMEOUT`, `STUB_CANCEL_*`)으로 우리 서버의 성공·실패·지연 응답을 흉내 냅니다.
- 어떤 거래를 기록했고 취소했는지 메모리에 기억해서 X2에 `CANCELED` / `DUPLICATE` / `NOT_RECORDED`를 구분해 응답합니다. 서버를 재시작하면 초기화됩니다.
- 실제 우리 서버가 같은 주소(`/api/external/payments`)를 쓰므로, `MERCHANT_BASE_URL`만 바꾸면 stub과 진짜 서버를 오갈 수 있습니다.

---

## 10. 자동 테스트

테스트 49개(+ 컨텍스트 로드 1개)입니다. 새로 만든 49개는 **DB·네트워크 없이** 실행되므로 MySQL 컨테이너나 `.env` 없이 어디서든 돌릴 수 있습니다.

```bash
# DB 없이 돌아가는 테스트만 실행 (권장)
./gradlew test --tests '*PaymentTest' --tests '*AccountTest' --tests '*MerchantResponseTest' \
               --tests '*MerchantClientTest' --tests '*PaymentServiceTest'

# 전체 실행 (MockPayApplicationTests가 DB 연결을 쓰므로 .env와 MySQL 컨테이너 필요)
./gradlew test
```

결과 리포트는 `build/reports/tests/test/index.html`에서 볼 수 있습니다.

| 테스트 클래스 | 개수 | 방식 | 확인하는 내용 |
|---|---|---|---|
| `Payment/Entity/PaymentTest` | 9 | 순수 단위 | 상태 전이 규칙. 허용되지 않는 전이는 409 `INVALID_PAYMENT_STATUS` |
| `Account/Entity/AccountTest` | 6 | 순수 단위 | 입금·출금, 0원 이하 입금 거부, 잔액 초과 출금 거부, `canPay` 경계값 |
| `Client/MerchantResponseTest` | 5 | 순수 단위 | HTTP 코드 → 성공 / `MERCHANT_REJECTED` / `MERCHANT_ERROR` / `MERCHANT_TIMEOUT` 분류 |
| `Client/MerchantClientTest` | 5 | `MockRestServiceServer` | X1·X2 요청 형식(메서드, 경로, `X-API-KEY`, JSON 본문, X2는 본문 없음), 4xx·5xx·연결 실패 처리 |
| `Payment/Service/PaymentServiceTest` | 24 | Mockito | 결제 만들기·거절·승인·취소·내역 조회 서비스 규칙 (아래 표) |

### PaymentServiceTest가 확인하는 시나리오

| 기능 | 시나리오 |
|---|---|
| M2 만들기 | PENDING 저장, 가맹점명 앞뒤 공백 제거, `paidAt` 서울 시각 변환 / 없는 통장 404 |
| M4 거절 | PENDING → REJECTED(MANUAL) / 이미 승인된 결제 409 / 없는 거래 404 |
| M3 승인 | 2xx: APPROVED·잔액 차감·`PAYMENT` 원장(음수)·성공 기록 / X1 본문의 `paidAt`에 `+09:00` |
| | 잔액 부족: X1 전송 안 함, REJECTED(INSUFFICIENT_BALANCE) / 잔액 == 금액이면 승인(경계값) |
| | 4xx·5xx: FAILED, 잔액 그대로, 망취소 없음 |
| | 타임아웃: FAILED(MERCHANT_TIMEOUT) 후 망취소 X2 **1회**, 호출 기록 2건(`APPROVE` 실패 + `NET_CANCEL` 성공) |
| | 망취소도 실패: 예외 없이 FAILED 유지, 실패 기록 남김, 재시도 없음 |
| | PENDING 아님 409 / 없는 거래 404 (X1 전송 안 함) |
| M5 취소 | 2xx: CANCELED·잔액 환불·`REFUND` 원장(양수)·성공 기록 |
| | X2 4xx·5xx·타임아웃: 502 `CANCEL_NOT_DELIVERED`, 결제는 APPROVED·잔액 그대로, 실패 기록 남김 |
| | APPROVED 아님 409 (X2 전송 안 함) / 없는 거래 404 |
| M6 내역 | `from > to` 400 / 없는 통장 404 / 조회 범위가 `[from 00:00, to+1일 00:00)` |

### 테스트 작성 방식

- **서비스 테스트**: 리포지토리와 `MerchantClient`를 Mockito 가짜로 바꾸고, `Clock`은 `2026-12-03 12:00 KST`로 고정해서 시각도 검증합니다. 잔액·상태는 실제 `Account`·`Payment` 객체에 반영되므로 결과를 값으로 확인할 수 있습니다.
- **`MerchantClientTest`**: `MockRestServiceServer`로 우리 서버 대신 응답해 주므로 실제 8080 서버가 필요 없습니다. `connectionFailureIsTimeout`은 `IOException`을 던져 연결 실패 시 예외 없이 `MERCHANT_TIMEOUT`이 되는지 봅니다.
- **트랜잭션 롤백, 행 잠금(`FOR UPDATE`), 실제 SQL(`findHistory`)은 DB가 필요**해서 이 테스트들이 검증하지 않습니다. 그 부분은 7-4(stub)나 `merchant-integration.http`로 확인합니다.

---

## 11. 진행 현황 / TODO

- [x] M1 통장 만들기, M7 입금
- [x] M2 결제 만들기, M3 승인(X1), M4 거절, M6 결제 내역
- [x] 공통 오류 처리, 원장·호출 기록 저장
- [x] M5 결제 취소 (X2 전송, 성공 시 환불 + `REFUND` 원장, 실패 시 502 `CANCEL_NOT_DELIVERED`로 승인 상태 유지)
- [x] 타임아웃 시 망취소(X2) 1회 (`NET_CANCEL`)
- [x] stub 프로필(X1·X2 흉내), 웹 콘솔(`static/index.html`), 우리 서버 연동 테스트용 `.http` 모음
- [x] 자동 테스트 49개 (엔티티·응답 분류·우리 서버 호출·결제 서비스, DB 불필요) — 10장 참고
- [ ] DB가 필요한 통합 테스트 (행 잠금, 트랜잭션 롤백, `findHistory` SQL, 컨트롤러 검증·오류 응답)
- [ ] `AccountService`의 `@Transactional`을 Spring 것(`org.springframework.transaction.annotation`)으로 통일 (현재 `jakarta.transaction.Transactional` 사용)
