# Mock Pay 스터디 노트

> 이 프로젝트를 공부·설명할 수 있도록 **무엇을 / 왜 / 어떻게 / 어떤 문제가 있었는지**를 한 곳에 정리한 문서입니다.
> API 명세·실행법은 `README_mockpay.md`, 변경 이력은 `TROUBLESHOOTING.md`가 원본입니다. 이 문서는 "이해"가 목적입니다.
> 코드 인용은 현재 코드 기준이며, 확인하지 못한 추정은 "추정"이라고 표시했습니다.

## 목차
1. [프로젝트 한눈에 보기](#1-프로젝트-한눈에-보기)
2. [왜 만들었나 — 문제 배경](#2-왜-만들었나--문제-배경)
3. [전체 아키텍처와 패키지 구조](#3-전체-아키텍처와-패키지-구조)
4. [DB 설계 (왜 이렇게 만들었나)](#4-db-설계-왜-이렇게-만들었나)
5. [도메인 모델과 상태 전이](#5-도메인-모델과-상태-전이)
6. [요청 흐름 (코드 따라가기)](#6-요청-흐름-코드-따라가기)
7. [핵심 설계 결정 — 왜 그렇게 했나](#7-핵심-설계-결정--왜-그렇게-했나)
8. [동시성과 트랜잭션](#8-동시성과-트랜잭션)
9. [외부 호출 계층 (MerchantClient)](#9-외부-호출-계층-merchantclient)
10. [공통 처리: 오류·시간·ID](#10-공통-처리-오류시간id)
11. [테스트 전략](#11-테스트-전략)
12. [겪은 문제와 해결 (트러블슈팅 요약)](#12-겪은-문제와-해결-트러블슈팅-요약)
13. [알려진 한계 (일부러 고치지 않은 것)](#13-알려진-한계-일부러-고치지-않은-것)
14. [면접·발표 예상 질문](#14-면접발표-예상-질문)
15. [공부 순서 추천](#15-공부-순서-추천)
16. [API별 흐름도](#16-api별-흐름도)
17. [클래스별 코드 설명](#17-클래스별-코드-설명)

---

## 1. 프로젝트 한눈에 보기

| 항목 | 내용 |
|:---|:---|
| 한 줄 설명 | 우리 팀 서버(가계부 서버)에 **결제 이벤트를 보내 주는 가짜 결제사(핀테크) 서버** |
| 소속 | 프로그래머스 2차 프로젝트 07팀 (mock-pay 파트) |
| 스택 | Java 25, Spring Boot 4.2.0 (Web MVC, Data JPA, Validation), MySQL 8.4(Docker), Lombok |
| 포트 | mock-pay **8081**, 우리 서버 **8080** |
| 외부 호출 | Spring `RestClient` → 우리 서버 (실제 카드사·PG 호출 없음) |
| 테스트 | 단위·컨트롤러 80개 + DB 통합 15개 (Testcontainers) |

핵심 기능 (API 번호는 팀 명세의 번호)

| 번호 | 기능 | 방향 |
|:---:|:---|:---|
| M1 | 통장 만들기 | 클라이언트 → mock-pay |
| M8 | 통장 조회 (추가) | 우리 서버/클라이언트 → mock-pay |
| M7 | 입금 | 클라이언트 → mock-pay |
| M2 | 결제 만들기 (`PENDING`) | 클라이언트 → mock-pay |
| M3 | 결제 승인 → **X1 전송** | mock-pay → 우리 서버 |
| M4 | 결제 직접 거절 | 클라이언트 → mock-pay |
| M5 | 결제 취소 → **X2 전송** (추가) | mock-pay → 우리 서버 |
| M6 | 결제 내역 (기간·페이징) | 클라이언트 → mock-pay |
| X1 / X2 | 승인 전송 / 취소 전송 | `POST /api/external/payments[/{txId}/cancel]` + `X-API-KEY` |

---

## 2. 왜 만들었나 — 문제 배경

- 우리 팀 서비스는 **가계부**입니다. 카드 결제가 일어나면 "지출"이 자동 기록돼야 합니다.
- 그런데 개발·시연 중에 **진짜 카드사/핀테크 연동은 불가능**합니다(비용, 계약, 개인정보).
- 그래서 "결제가 일어났다"는 이벤트를 **대신 만들어 우리 서버로 쏴 주는 가짜 결제사**가 필요했고, 그게 mock-pay입니다.
- 단순히 요청만 보내면 끝이 아닙니다. 실제 결제 시스템이 겪는 **어려운 상황**(잔액 부족, 응답 지연, 서버 다운, 중복 요청, 취소 실패)을 **재현**해야 우리 서버의 방어 로직을 검증할 수 있습니다. 이게 이 프로젝트의 진짜 가치입니다.

즉 mock-pay는 "CRUD 서버"가 아니라 **분산 시스템에서 두 서버의 상태를 어긋나지 않게 맞추는 문제**를 작게 구현한 것입니다.

---

## 3. 전체 아키텍처와 패키지 구조

```
[클라이언트/웹 콘솔/.http]        [Mock Pay :8081]                          [우리 서버 :8080]
  M1 통장 만들기  ───────────▶  mock_account
  M7 입금        ───────────▶  mock_account + mock_ledger
  M2 결제 만들기  ───────────▶  mock_payment (PENDING)
  M3 승인        ───────────▶  잔액 확인 → X1 ───────────────────────▶  POST /api/external/payments
                                 ├ 2xx        : APPROVED (차감·원장·호출기록)
                                 ├ 4xx/5xx    : FAILED
                                 ├ 응답 타임아웃: FAILED + 망취소 X2 1회
                                 ├ 연결 실패   : FAILED (망취소 없음)
                                 └ 잔액 부족   : REJECTED (X1 안 보냄)
  M5 취소        ───────────▶  X2 ──────────────────────────────────▶  POST .../{txId}/cancel
                                 ├ 2xx : CANCELED + 환불
                                 └ 실패: APPROVED 유지 + 502
```

### 계층 구조 (전형적인 3계층 + 외부 클라이언트)

```
Controller  →  Service  →  Repository  →  MySQL
                  │
                  └──▶ MerchantClient ──▶ 우리 서버(HTTP)
```

| 패키지 | 역할 | 대표 클래스 |
|:---|:---|:---|
| `Account` | 통장·입금·원장 | `AccountController`, `AccountService`, `Account`, `Ledger` |
| `Payment` | 결제 생성·승인·거절·취소·내역, 호출 기록 | `PaymentService`, `Payment`, `Delivery` |
| `Client` | 우리 서버 호출(X1·X2)과 응답 분류 | `MerchantClient`, `MerchantResponse`, `RestClientConfig` |
| `Stub` | 가짜 우리 서버 (`stub` 프로필에서만) | `StubMerchantController` |
| `global` | 오류 처리, 시간, 페이지 응답 | `GlobalExceptionHandler`, `ErrorCode`, `DateTimes`, `ClockConfig` |

**왜 도메인별(Account/Payment)로 나눴나?** 변경 이유가 다르기 때문입니다. 통장 규칙(입출금)과 결제 규칙(상태 전이·외부 전송)은 따로 바뀝니다. 다만 `PaymentService`가 `Account`·`Ledger`를 함께 다루는데, 결제 승인이 곧 잔액 변경이라 불가피한 의존입니다.

---

## 4. DB 설계 (왜 이렇게 만들었나)

`DB/schema.sql`에 DDL을 두고, JPA는 `ddl-auto: validate`로 **검사만** 합니다.

> **왜 `validate`?** 테이블을 Hibernate가 자동 생성하면 CHECK·콜레이션·인덱스 같은 세밀한 제약을 통제할 수 없습니다. SQL을 사람이 직접 쓰고, 엔티티와 어긋나면 서버 시작 단계에서 바로 실패하게 해 둔 것입니다. (통합 테스트 `MockPayApplicationTests`가 이 일치를 확인)

### 4.1 테이블 4개

```
mock_account ─┬─< mock_payment ─┬─< mock_delivery
              │                 │
              └─< mock_ledger >─┘   (payment_id는 입금이면 NULL)
```

| 테이블 | 한 줄 설명 | 핵심 제약 |
|:---|:---|:---|
| `mock_account` | 가짜 통장 | `fintech_use_num` 24자리 숫자 UNIQUE, `balance >= 0` CHECK |
| `mock_payment` | 결제 | `transaction_id` UNIQUE, 금액 1~1천만 CHECK, **상태별 컬럼 조합 CHECK** |
| `mock_ledger` | 잔액이 바뀔 때마다 한 줄 | `UNIQUE(payment_id, entry_type)`, 부호 CHECK |
| `mock_delivery` | 우리 서버 호출 한 번당 한 줄 | `(status='SUCCESS') = (error_type IS NULL)` |

### 4.2 눈여겨볼 설계 포인트

**① 상태별 CHECK 제약 (`ck_mock_payment_state`)**
- `PENDING`이면 승인·거절·취소 시각과 사유가 모두 NULL, `APPROVED`면 `approved_at`만 NOT NULL … 식으로 상태와 컬럼이 항상 일치해야만 저장됩니다.
- 왜? 애플리케이션 버그로 "APPROVED인데 승인 시각이 없는" 데이터가 생기는 걸 **DB가 마지막 방어선으로 차단**합니다. 코드(엔티티 `requireStatus`) + DB(CHECK)의 **이중 방어**입니다.

**② 원장(`mock_ledger`)을 따로 둔 이유**
- `balance` 컬럼 하나만 두면 "왜 이 잔액이 됐는지" 추적이 안 됩니다. 잔액이 바뀔 때마다 `DEPOSIT(+) / PAYMENT(-) / REFUND(+)`와 **거래 직후 잔액(`balance_after`)**을 한 줄씩 남깁니다. (회계의 복식부기까지는 아니고 "거래 내역장" 수준)
- `UNIQUE(payment_id, entry_type)`: **같은 결제를 두 번 출금하거나 두 번 환불**하는 걸 DB가 막습니다. 동시성 버그가 코드를 뚫고 와도 여기서 걸립니다.
- `ck_mock_ledger_payment`: `(entry_type = 'DEPOSIT') = (payment_id IS NULL)` — 입금만 결제가 없다는 규칙을 DB가 강제.

**③ `mock_delivery` (호출 기록)**
- 우리 서버를 호출할 때마다 **성공/실패와 관계없이** 한 줄 기록(HTTP 코드, 응답 result, 오류 유형, 요청·응답 시각).
- 왜? "결제는 FAILED인데 우리 서버엔 지출이 남아 있다" 같은 불일치를 나중에 추적하려면 **무엇을 언제 보냈고 뭐가 돌아왔는지** 증거가 있어야 합니다.
- `trigger_type`: `USER`(M3·M5) vs `NET_CANCEL`(타임아웃 후 자동 망취소). 사람이 낸 취소인지 시스템이 낸 건지 구분.

**④ `transaction_id`에 `utf8mb4_0900_bin` 콜레이션**
- 기본 콜레이션(`_unicode_ci`)은 대소문자를 구분하지 않아 `tx_..._ABCD`와 `tx_..._abcd`를 같은 값으로 봅니다. 거래 ID는 **대소문자 구분(binary)** 해야 정확하므로 컬럼에만 따로 지정했습니다.

**⑤ 인덱스**
- `idx_mock_payment_account_paid (account_id, paid_at)` → M6(통장별 기간 조회, 결제 시각 내림차순)
- `idx_mock_ledger_account_id (account_id, id)` → 입출금 내역 최신순 페이징
- `idx_mock_delivery_payment (payment_id, id)` → 결제별 호출 이력

**⑥ 금액 타입**
- 통장 잔액·원장은 `BIGINT`(`long`), 결제 금액은 `INT`(`int`, 최대 1천만이라 충분). 서로 단위가 다른 점에 유의 (`Ledger.payment`는 `-payment.getAmount()`를 `long`으로 넣음).

---

## 5. 도메인 모델과 상태 전이

### 5.1 결제 상태 (`PaymentStatus`)

```
                ┌── approve(X1 2xx) ──────────────▶ APPROVED ── cancel(X2 2xx) ──▶ CANCELED
                │
PENDING ────────┼── reject(M4 수동 / 잔액 부족) ──▶ REJECTED
 (M2 생성)      │
                └── fail(X1 4xx·5xx·타임아웃·연결실패) ▶ FAILED
```

| 상태 | 의미 | 사유 컬럼 |
|:---|:---|:---|
| `PENDING` | 만들어졌지만 아직 처리 전 | — |
| `APPROVED` | 우리 서버가 X1을 받아 줌, 잔액 차감 완료 | — |
| `REJECTED` | 승인 안 함 | `RejectReason`: `MANUAL`(M4), `INSUFFICIENT_BALANCE` |
| `FAILED` | 승인하려 했으나 우리 서버와의 통신 실패 | `FailureReason`: `MERCHANT_REJECTED`(4xx), `MERCHANT_ERROR`(5xx), `MERCHANT_TIMEOUT`, `MERCHANT_UNREACHABLE` |
| `CANCELED` | 승인 후 취소, 환불 완료 | — |

**REJECTED와 FAILED의 차이** (자주 헷갈림)
- `REJECTED`: **결제사(mock-pay)가 내린 결정**. 잔액이 모자라거나 사람이 거절. 우리 서버로는 아예 안 보냄.
- `FAILED`: 결제사는 승인하려 했는데 **우리 서버와의 통신/응답이 실패**해서 못 한 것.

### 5.2 상태 규칙은 엔티티가 가진다 (`Payment`)

```java
public void approve(LocalDateTime now) {
    requireStatus(PaymentStatus.PENDING);   // PENDING이 아니면 409 INVALID_PAYMENT_STATUS
    this.status = PaymentStatus.APPROVED;
    ...
}
```

- **왜 서비스가 아니라 엔티티 안에?** 어디서 호출하든(다른 서비스, 테스트, 나중에 추가될 API) 잘못된 전이가 **구조적으로 불가능**하도록. 서비스의 `if`는 빠뜨릴 수 있지만 엔티티 메서드는 우회할 수 없습니다. (풍부한 도메인 모델, "Tell, Don't Ask")
- 생성자는 `private`, 생성은 정적 팩토리 `Payment.create(...)`로만 → 항상 `PENDING`으로 시작하도록 강제. `@NoArgsConstructor(PROTECTED)`는 JPA 요구사항 때문.
- `Account`도 같은 원칙: `deposit`/`withdraw`가 0 이하·잔액 초과를 직접 막고, `canPay`로 사전 확인.

### 5.3 승인 전에 `canPay`, 차감 때 또 `withdraw` 검사 — 중복 아닌가?
- 중복처럼 보이지만 역할이 다릅니다. `canPay`는 "**X1을 보내기 전** 미리 걸러내기"(불필요한 외부 호출 방지), `withdraw`의 검사는 "**불변식 보호**"(무슨 일이 있어도 잔액이 음수가 되지 않게). 앞은 흐름 제어, 뒤는 안전장치입니다.

---

## 6. 요청 흐름 (코드 따라가기)

### 6.1 M1 통장 만들기 / M7 입금
```
AccountController.open  →  AccountService.open
   → FintechUseNumGenerator.generate()   (24자리 난수, existsBy로 중복 확인, 최대 5회)
   → Account.open(...)  → save
AccountController.deposit → AccountService.deposit  (@Transactional)
   → accountRepository.findByFintechUseNumForUpdate   (행 잠금 SELECT ... FOR UPDATE)
   → account.deposit(amount)  → Ledger.deposit 저장(balance_after 기록)
```
- 입금도 **행 잠금**을 겁니다. 동시에 두 입금이 같은 잔액을 읽고 각자 더하면 한쪽이 사라지는 **lost update**가 나기 때문입니다. (통합 테스트: 동시 입금 8건의 잔액·원장 일치)

### 6.2 M2 결제 만들기
```
PaymentController.create → PaymentService.create
   → 통장 조회(없으면 404)
   → paidAt: 요청의 OffsetDateTime → 서울 LocalDateTime(초 단위 절삭)
   → TransactionIdGenerator.generate()   // tx_yyyyMMdd_XXXXXXXX
   → Payment.create(PENDING) → save
```
- `paidAt`은 과거·미래 모두 허용합니다. "이 결제가 가계부의 어느 기간에 속하는지" 판단은 **우리 서버 몫**이기 때문입니다. 가계부 서버의 챌린지(기간 제한) 로직을 테스트하려면 옛날·미래 날짜로 결제를 만들 수 있어야 합니다.
- 거래 ID에서 `0/O`, `1/I` 등 헷갈리는 글자를 뺀 문자 집합(`ABCDEFGHJKLMNPQRSTUVWXYZ23456789`)을 씁니다.

### 6.3 M3 승인 (가장 중요) — `PaymentService.approve`

```
① findByTransactionIdForUpdate (결제 행 잠금)   → 없으면 404
   PENDING 아니면 409  (X1 안 보냄)
② findByIdForUpdate (통장 행 잠금)
③ canPay? 아니면 REJECTED(INSUFFICIENT_BALANCE), X1 안 보냄, 200
④ merchantClient.sendApproved(X1)  ← 이 동안 잠금 유지
⑤ 결과 반영
     2xx           → applyApproved : 차감 + APPROVED + 원장(PAYMENT, 음수) + 호출기록(SUCCESS)
     그 외          → applyFailed   : FAILED + 호출기록(FAILED)
                       └ 타임아웃일 때만 netCancel(X2 1회)
```

결과 매핑 표

| 우리 서버 응답 | 결제 | 잔액 | 망취소 | 이유 |
|:---|:---|:---|:---:|:---|
| 2xx | APPROVED | 차감 | — | 정상 |
| 4xx | FAILED(`MERCHANT_REJECTED`) | 유지 | ✗ | 우리 서버가 "처리 안 함"을 **명확히 응답** |
| 5xx | FAILED(`MERCHANT_ERROR`) | 유지 | ✗ | 위와 같음 |
| 응답 시간 초과 | FAILED(`MERCHANT_TIMEOUT`) | 유지 | **✓ 1회** | **받았는지 모름** → 되돌려야 안전 |
| 연결 실패 | FAILED(`MERCHANT_UNREACHABLE`) | 유지 | ✗ | **닿지 못했음이 확실** |
| 잔액 부족 | REJECTED | 유지 | ✗ | X1 자체를 안 보냄 |

> 승인 API는 **FAILED·REJECTED여도 HTTP 200**입니다. "API 호출 자체는 성공했고, 결제 결과가 실패"인 것을 상태 필드로 표현하기 때문입니다. (409는 "지금 상태에서 이 요청을 할 수 없음")

### 6.4 M5 취소 — `PaymentService.cancel`
```
① 결제 행 잠금, APPROVED 아니면 409 (X2 안 보냄)
② 통장 행 잠금 (승인과 같은 순서: 결제 → 통장)
③ X2 전송
④-1 2xx → CANCELED + 환불(deposit) + 원장(REFUND, 양수) + 호출기록
④-2 실패 → 결제·잔액 그대로(APPROVED) + 호출기록만 남기고 502 CANCEL_NOT_DELIVERED
```
- **환불은 우리 서버가 취소를 받아 준 "뒤"에만** 합니다. 먼저 환불하고 X2가 실패하면 "돈은 돌려줬는데 가계부엔 지출이 남는" 불일치가 되기 때문. 그래서 실패 시 APPROVED를 유지.
- X2의 2xx에는 `CANCELED`, `DUPLICATE`(이미 취소됨), `NOT_RECORDED`(받은 적 없음)가 있는데 모두 "우리 서버 쪽엔 지출이 없는 상태"이므로 성공으로 취급.

### 6.5 M6 결제 내역
- `from~to`를 `[from 00:00, (to+1일) 00:00)` 반열린 구간으로 변환 (`to` 하루 전체 포함). `23:59:59`로 끝내면 `23:59:59.5` 같은 값이 누락되므로 **다음 날 0시 미만**이 정석.
- 클라이언트가 보낸 `sort`를 무시: `PageRequest.of(page, size)`로 정렬을 지우고 쿼리의 `order by paidAt desc, id desc`만 사용. (동일 시각 결제의 순서가 매번 달라지지 않게 `id desc`를 2차 키로)
- 페이지 크기: 기본 20, 최대 50 (`application.yml`).

---

## 7. 핵심 설계 결정 — 왜 그렇게 했나

| # | 결정 | 이유 | 대안·트레이드오프 |
|:---:|:---|:---|:---|
| 1 | **재시도 없음** (X1·X2 모두 1회) | 재시도는 중복 처리 위험을 키우고, 실패 시나리오 재현이 목적이라 결과가 결정적이어야 함 | 실제 PG는 멱등키 + 재시도 |
| 2 | **타임아웃일 때만 망취소** | 결과를 모르는 유일한 경우 | 4xx·5xx는 명확한 응답이라 불필요 |
| 3 | **연결 실패는 망취소 안 함** (`UNREACHABLE` 분리) | 닿지 못했으면 되돌릴 게 없고, 불필요한 대기·가짜 경고만 생김 | 오탐 시 위험 → 좁게 판정 (§9) |
| 4 | **잔액 부족은 X1을 보내지 않음** | 우리 서버에 불필요한 이벤트를 만들지 않기 위해 | — |
| 5 | **환불은 X2 성공 후에만** | 양쪽 상태 일관성 | 실패 시 APPROVED 유지 + 502 |
| 6 | **상태 규칙을 엔티티에** | 우회 불가한 불변식 | 서비스에 두면 빠뜨릴 수 있음 |
| 7 | **DB CHECK/UNIQUE로 이중 방어** | 코드 버그가 데이터를 오염시키지 못하게 | 스키마가 MySQL 전용이 됨(H2 불가) |
| 8 | **`Clock` 주입** (`LocalDateTime.now()` 직접 호출 안 함) | 테스트에서 시각을 고정해 정확히 비교 가능 | — |
| 9 | **`paidAt`을 X1에 그대로 전달 (+09:00)** | 승인 시각이 아닌 **결제 시각**이 가계부 기간 판정 기준 | 오프셋이 없으면 우리 서버가 400 |
| 10 | **`open-in-view: false`** | 컨트롤러·뷰 단계까지 DB 커넥션을 쥐지 않게(트랜잭션 범위 명확) | LazyInitializationException을 서비스 안에서 해결해야 함 |
| 11 | **오류 응답 문구를 `ErrorCode`로 고정** | 404 사유(통장/결제)를 응답 문구로 구분해 정보를 흘리지 않고 일관성 유지 | — |
| 12 | **stub 프로필** | 우리 서버 없이도 모든 분기(타임아웃, 4xx, 5xx, 취소 실패)를 재현 | 운영에 섞이지 않게 `@Profile("stub")` |

---

## 8. 동시성과 트랜잭션

### 8.1 비관적 락 (`PESSIMISTIC_WRITE` = `SELECT ... FOR UPDATE`)
```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select p from Payment p where p.transactionId = :transactionId")
Optional<Payment> findByTransactionIdForUpdate(...)
```
- **시나리오**: 같은 결제에 승인 요청이 동시에 3번 들어오면? 락이 없으면 3개가 모두 `PENDING`을 보고 X1을 3번 보내고 잔액을 3번 차감합니다.
- 락이 있으면 1번째가 잡고 있는 동안 나머지는 대기, 1번째 커밋 후 2·3번째는 `APPROVED`를 보고 **409**. → X1 1회, 차감 1번.
- **왜 낙관적 락(`@Version`)이 아니라 비관적 락?** 낙관적 락은 충돌 시 "이미 X1을 보낸 뒤" 실패하므로 **외부 호출을 되돌릴 수 없습니다**. 외부 호출 전에 직렬화해야 해서 비관적 락이 맞습니다.

### 8.2 락 순서: 결제 → 통장 (데드락 방지)
- 승인과 취소 모두 **결제 먼저, 통장 나중에** 잠급니다.
- 만약 승인은 "결제→통장", 취소는 "통장→결제"로 잠그면 서로 상대가 쥔 것을 기다리는 **데드락**이 납니다. 모든 코드가 **같은 순서로 락을 잡는다**는 규칙이 데드락의 기본 예방책입니다.
- 같은 통장의 서로 다른 결제 2건 동시 승인도 통장 락으로 직렬화되어 잔액이 음수가 되지 않습니다. (통합 테스트로 확인)

### 8.3 `@Transactional` 사용 방식

| 메서드 | 설정 | 이유 |
|:---|:---|:---|
| `approve`, `create`, `reject`, `deposit`, `open` | 기본 | 쓰기 |
| `getHistory`, `find` | `readOnly = true` | 읽기 전용 표시(더티체킹 스냅샷 생략, 의도 표현) |
| `cancel` | `noRollbackFor = BusinessException.class` | 아래 참고 |

**`noRollbackFor`가 왜 필요한가?**
- Spring은 `RuntimeException`이면 기본적으로 **롤백**합니다. `cancel`이 X2 실패로 502(`BusinessException`)를 던지면 `mock_delivery`에 방금 저장한 "실패 기록"까지 롤백돼 **증거가 사라집니다**.
- 이 경로에서는 결제·통장을 바꾸지 않으므로 커밋해도 안전 → 예외는 던지되 커밋.
- 이건 통합 테스트가 증명합니다. `noRollbackFor`를 지우면 "호출 기록 커밋" 테스트가 실패하는 것을 직접 확인.
- ⚠ 단점: `BusinessException` 전체에 적용돼 범위가 넓습니다. 지금은 `cancel`에서 던지는 `BusinessException`들이 모두 "아직 변경 전"이거나 "기록만 남긴 뒤"라 안전하지만, 나중에 `cancel` 중간에 상태를 바꾼 뒤 `BusinessException`을 던지는 코드를 추가하면 롤백되지 않아 위험합니다.

### 8.4 같은 클래스 내부 호출 주의 (`@Transactional`과 프록시)
- `applyApproved`, `applyFailed`, `netCancel`은 `private` 메서드라 별도 트랜잭션이 아니라 **`approve`의 트랜잭션 안에서 실행**됩니다. 같은 클래스 안의 `@Transactional` 메서드를 `this.`로 호출하면 프록시를 거치지 않아 어노테이션이 무시되는 것이 Spring AOP의 한계입니다. (TROUBLESHOOTING #5의 개선안이 `TransactionTemplate`/별도 서비스를 요구하는 이유)

---

## 9. 외부 호출 계층 (MerchantClient)

### 9.1 구성
- `RestClientConfig`: `RestClient` 빈 생성 — baseUrl, **기본 헤더 `X-API-KEY`**, 연결 3초/응답 5초 타임아웃, 요청 로그 인터셉터(API 키는 로그에 안 찍음).
- `MerchantProperties`: `application.yml`의 `mock-pay.merchant.*`를 타입 안전하게 바인딩 (`@EnableConfigurationProperties`).
- `MerchantClient`: `sendApproved`(X1), `sendCanceled`(X2) → 공통 `execute`.
- `MerchantResponse`: 응답을 **도메인 언어로 번역**하는 값 객체(record).

### 9.2 왜 `exchange`를 썼나
- `retrieve()`는 4xx·5xx에서 **예외**를 던집니다. 이 프로젝트는 4xx와 5xx를 **다르게 취급**하고 본문(`result`/`code`)도 기록해야 하므로, 예외 없이 응답을 그대로 받는 `exchange`로 직접 분류합니다.
- 본문 파싱 실패는 `null`로 삼켜 분류(상태 코드)만으로도 동작하게 함.

### 9.3 실패 분류 — 이 프로젝트의 핵심 아이디어

```
HTTP 응답을 받음   2xx → 성공 / 4xx → MERCHANT_REJECTED / 그 외 → MERCHANT_ERROR
응답을 못 받음     ResourceAccessException
                    ├ 원인 체인에 ConnectException·UnknownHostException·NoRouteToHostException
                    │   또는 "connect"가 든 SocketTimeoutException  →  UNREACHABLE (닿지 못함 확실)
                    └ 그 외(읽기 시간 초과, 연결 재설정 등)         →  TIMEOUT    (닿았는지 모름)
```

핵심 질문은 **"요청이 상대에게 도달했는가?"** 입니다.

| 상황 | 도달 여부 | 따라서 |
|:---|:---:|:---|
| 4xx/5xx 응답 | 도달함, 처리 안 했다고 **응답함** | 되돌릴 것 없음 |
| 연결 실패 | **도달 못함 (확실)** | 되돌릴 것 없음 |
| 응답 시간 초과 | **모름** (상대가 처리했을 수도) | 망취소로 안전하게 되돌림 |

- 판정이 애매하면 **망취소를 보내는 쪽(안전한 쪽)**으로 떨어지게 설계했습니다. "닿지 못함이 확실한 경우"만 좁게 `UNREACHABLE`.
- ⚠ 약점: JDK는 연결 시간 초과와 읽기 시간 초과 모두 `SocketTimeoutException`이라 **메시지 문자열**("connect")로 구분합니다. 메시지 형식이 바뀌면 `TIMEOUT`으로 떨어지므로 위험한 방향(보상 누락)이 아니라 안전한 방향으로 실패합니다.

### 9.4 망취소 (Net Cancel)
- **개념**: 요청을 보냈는데 응답이 안 와서 결과를 알 수 없을 때, "그 거래를 취소해 달라"는 요청을 보내 **양쪽 상태를 없던 일로 맞추는** 결제 업계의 관행(카드 승인 망상취소).
- 이 프로젝트: X1 타임아웃 → 결제는 `FAILED`로 확정 → 우리 서버가 혹시 기록했을 수 있으니 X2 1회 전송(`NET_CANCEL`).
- 우리 서버가 `NOT_RECORDED`로 답해도 성공(애초에 없었으니 목적 달성).
- 망취소마저 실패하면: 호출 기록(`NET_CANCEL` FAILED) + 경고 로그를 남기고 **사람이 확인**. 재시도하지 않음.
- stub의 `STUB_TIMEOUT`이 이 경로의 한계를 보여줌: mock-pay는 5초에 포기 → X2가 먼저 도착해 `NOT_RECORDED` → 우리 서버는 **6초 뒤 X1을 기록**(늦게 도착한 요청 문제). 완벽한 해결이 아니라 현실의 어려움을 재현한 시나리오입니다.

---

## 10. 공통 처리: 오류·시간·ID

### 10.1 오류 처리
- `BusinessException(ErrorCode)` 하나로 서비스 규칙 위반을 표현 → `GlobalExceptionHandler`(`@RestControllerAdvice`)가 `ErrorResponse{code, message, fieldErrors}`로 통일.
- 처리하는 예외: 본문 검증(`MethodArgumentNotValidException`), 경로·쿼리 검증(`HandlerMethodValidationException`, Spring 6.1+의 메서드 검증), 타입 변환 실패, 필수 파라미터 누락, JSON 문법 오류, 잘못된 Content-Type, 없는 URL(404), 잘못된 메서드(405), 그 외 모든 예외(500).
- **500은 고정 문구만** 응답하고 상세는 로그에만 (내부 정보 노출 방지).
- 컨트롤러 경로 변수 검증은 `@Pattern` — DB에 가기 전에 400으로 끝내 404(없음)와 의미를 분리.

### 10.2 시간
- 저장은 시간대 없는 `LocalDateTime`(서울 기준), 외부로 나갈 때만 `OffsetDateTime`(`+09:00`)로 변환 (`DateTimes.toOffset`).
- JVM·JDBC·Jackson·MySQL·Docker 모두 `Asia/Seoul`/`+09:00`으로 맞춰 시간대 불일치를 차단 (`application.yml`, `docker-compose.yml`, `ClockConfig`).
- 초 단위 절삭(`truncatedTo(SECONDS)`): DB `DATETIME`은 소수초를 반올림할 수 있어 코드의 값과 DB 값이 달라지는 문제를 피함.

### 10.3 ID 생성
- 핀테크이용번호: 24자리 난수 → `existsBy` 확인 → 최대 5회. 5회 모두 겹치면 `IllegalStateException`(→ 500).
- 거래 ID: `tx_yyyyMMdd_XXXXXXXX`.
- ⚠ `exists` 확인 후 `save` 사이의 경쟁(TOCTOU)은 이론상 가능하지만, 확률이 극히 낮고 **UNIQUE 제약이 최종 방어**합니다. (겹치면 500)

---

## 11. 테스트 전략

테스트 피라미드: 빠르고 많은 단위 → 적고 느린 통합.

| 계층 | 도구 | 개수 | 무엇을 확인 | 실행 |
|:---|:---|:---:|:---|:---|
| 순수 단위 | JUnit5 | `PaymentTest` 9, `AccountTest` 6, `MerchantResponseTest` 6 | 상태 전이, 입출금, 코드 분류 | `./gradlew test` |
| 서비스 단위 | Mockito | `PaymentServiceTest` 25, `AccountServiceTest` 2 | 분기 로직 (망취소 1회, 4xx는 망취소 없음 등) | 〃 |
| HTTP 클라이언트 | `MockRestServiceServer` | `MerchantClientTest` 8 | 요청 형식, 예외 분류 | 〃 |
| 컨트롤러 | `@WebMvcTest` | 12 + 12 | 입력 검증 400, 오류 매핑 | 〃 |
| DB 통합 | **Testcontainers** MySQL 8.4 | 15 | 행 잠금, 롤백/커밋, `findHistory` SQL, 스키마 일치 | `./gradlew integrationTest` (Docker 필요) |

### 11.1 왜 통합 테스트가 필요했나
Mockito로는 **실제 DB에서만 드러나는 문제**를 못 잡습니다: 행 잠금, 트랜잭션 롤백·커밋 경계, 실제 SQL(범위·정렬), DB 제약.

### 11.2 왜 H2가 아니라 Testcontainers?
스키마가 MySQL 전용 기능(`CHECK ... REGEXP`, `utf8mb4_0900_bin`)과 `FOR UPDATE` 동작에 의존합니다. H2는 같은 결과를 보장하지 못합니다. 개발용 DB를 쓰면 데이터가 오염되므로 매번 깨끗한 컨테이너를 띄우고, **실제 `schema.sql`을 그대로 적용**합니다.

### 11.3 테스트가 "진짜 잡아내는지" 검증
통과하는 빈 테스트가 아님을 보이려고 코드를 일부러 망가뜨려 실패를 확인했습니다 (변이 테스트 방식의 수동 검증).
- `findByTransactionIdForUpdate`의 `@Lock` 제거 → 동시 승인 테스트 **실패**
- `cancel`의 `noRollbackFor` 제거 → 호출 기록 커밋 테스트 **실패**

### 11.4 테스트 기법 메모
- **`Clock` 고정**: 서비스가 `Clock`을 주입받아서 `2026-12-03 12:00 KST`로 고정 가능.
- **동시성 테스트**: 스레드를 같은 시점에 출발시키고, X1 응답을 300ms 지연시켜 첫 요청이 락을 쥔 동안 나머지가 끼어들게 만듦.
- **`@Transactional` 롤백 대신 `DELETE`로 정리**: 실제 커밋·다른 스레드 가시성을 검증해야 해서.
- **태그 분리**: `@Tag("integration")` + `excludeTags`로 `build`가 Docker 없이도 통과.
- **테스트가 못 다루는 것**: 서버를 실제로 띄운 전체 HTTP 흐름, 우리 서버와의 실제 연동 → stub 프로필과 `merchant-integration.http`로 수동 확인.

---

## 12. 겪은 문제와 해결 (트러블슈팅 요약)

`TROUBLESHOOTING.md`의 9개 항목을 "문제 → 원인 → 해결" 형태로 압축했습니다. (상세·꼬리질문은 원본 참고)

| # | 문제 | 원인 | 해결 | 결과 |
|:---:|:---|:---|:---|:---|
| 1 | 우리 서버가 통장 연결 때 번호 존재를 확인할 방법이 없음 | mock-pay에 조회 API 없음 | **M8 `GET /accounts/{번호}`** 추가 | 없는 번호는 404 |
| 2 | 자동 테스트가 사실상 없음(DB 필요한 1개) | 서비스가 DB·외부 서버에 직접 의존한다고 생각 | 생성자 주입을 활용해 **Mockito/`MockRestServiceServer`로 가짜 주입**, `Clock` 고정 | DB 없이 51개 → 80개 |
| 3 | `README`와 `README_mockpay`가 중복·불일치 | 같은 내용을 두 군데 작성 | `README`는 소개+링크, 상세는 한 곳 | 수정 지점 1곳 |
| 4 | `AccountService`만 Jakarta `@Transactional` 사용, 조회에 `readOnly` 없음 | IDE 자동 import가 섞임 | Spring 것으로 통일, 조회에 `readOnly` | 규칙 일관, 동작 불변 |
| 5 | 외부 호출을 트랜잭션 안에서 해 DB 커넥션·락을 최대 ~10초 점유 | "락→확인→X1→반영"을 한 트랜잭션으로 묶음 (동시에 이게 이중 승인 방지의 장점) | **의도적으로 미적용** (§13) | 한계로 문서화 |
| 6 | X1 성공 후 DB 반영이 실패하면 양쪽 상태 불일치 | 외부 호출은 롤백 불가 | **미적용**, 통합 테스트로 현재 동작을 고정 | 한계로 문서화 |
| 7 | **서버가 꺼져 있어도 TIMEOUT 처리 + 망취소를 보냄** | `ResourceAccessException`을 전부 타임아웃으로 처리 (도달 여부 구분 없음) | `MERCHANT_UNREACHABLE` 신설, 예외 원인 체인으로 판정, 망취소는 `isTimeout()`일 때만 | 불필요한 X2·기록·경고 제거, 원인 정확히 기록 |
| 8 | DB·`.env` 없으면 `build` 실패 | 유일한 통합 테스트가 개발 DB에 직접 연결, 같은 `test` 태스크 | `@Tag("integration")` 분리 + `integrationTest` 태스크 + Testcontainers | 처음 받은 사람도 바로 빌드 |
| 9 | 행 잠금·롤백·SQL을 자동 검증하지 못함 | 단위 테스트는 Repository를 가짜로 바꿈, H2는 MySQL과 다름 | Testcontainers 통합 테스트 15개 + 컨트롤러 테스트 24개 | 동시성·롤백을 자동 검증 |

### 가장 중요한 사례: #7 (연결 실패 vs 타임아웃)
> **이 이야기가 이 프로젝트의 가장 좋은 발표 소재입니다.**
- 처음엔 "응답 못 받음 = 타임아웃 = 망취소"로 단순하게 처리.
- 그런데 "서버가 꺼진" 경우와 "응답이 느린" 경우는 **되돌려야 하는지가 다르다**는 걸 발견. 원인에 따라 **후속 행동이 달라지면 상태 값도 분리**해야 합니다(같은 값이면 값만 보고 처리를 구분 못하고, 운영자도 원인을 모름).
- 판정이 틀릴 때의 **실패 방향**까지 고려: 모호하면 안전한 쪽(TIMEOUT→망취소)으로.

---

## 13. 알려진 한계 (일부러 고치지 않은 것)

고치지 않은 것도 **판단의 결과**입니다. "왜 안 고쳤나"를 답할 수 있어야 합니다.

| 한계 | 영향 | 안 고친 이유 | 고친다면 |
|:---|:---|:---|:---|
| **트랜잭션 안에서 외부 호출** (#5) | 느린 응답 시 커넥션·락 점유, 동시 승인이 많으면 풀 고갈 가능(추정, 부하 테스트 안 함) | 모의 서버라 동시 요청이 적고, 이 구조가 이중 승인 방지와 코드 단순함을 줌 | `PENDING→PROCESSING` 커밋 → 트랜잭션 밖 X1 → 결과 반영. 단 `PROCESSING` 복구 작업·CHECK 수정 필요 |
| **X1 성공 후 DB 실패 시 불일치** (#6) | 우리 서버엔 지출, mock-pay는 `PENDING` | 드문 경우, 실제 돈 아님, 보상 로직 비용 큼 | DB 실패 시 보상 X2, 또는 `PROCESSING` 도입 |
| **망취소 실패는 수동 확인** | 불일치 가능 | 재시도하면 복잡해짐, 기록·경고 로그는 남김 | 재시도 큐·스케줄러 |
| **늦게 도착한 X1** (`STUB_TIMEOUT`) | 망취소 X2가 X1보다 먼저 도착하면 우리 서버에 지출이 남음 | 네트워크 현실의 재현 목적 | 우리 서버 쪽 멱등키/지연 도착 처리 |
| **`noRollbackFor`가 넓음** | 향후 코드 변경 시 의도치 않은 커밋 | 현재 경로에선 안전 | 전용 예외로 좁히기 |
| **인증 없음** | 번호만 알면 잔액 조회 가능 | 개발용 모의 서버 | 실제라면 인증·마스킹 필요 |
| **`CLOSED` 통장 정책 없음** | 폐쇄 통장도 결제 가능 | 정책 미정 | 입금·승인 시 상태 검사 |
| **CI 없음** | 통합 테스트 자동 실행 안 됨 | 아직 미구성 | CI에 `integrationTest` 단계 추가 |

---

## 14. 면접·발표 예상 질문

**Q. 이 프로젝트가 풀려는 핵심 문제는?**
두 서버(mock-pay와 우리 서버) 사이에서, 네트워크 실패가 있어도 **상태가 어긋나지 않게** 하는 것입니다. 결제 승인·취소·망취소·잔액을 일관되게 유지하는 규칙을 구현했습니다.

**Q. 타임아웃이 나면 왜 망취소를 보내나요? 4xx/5xx는 왜 안 보내나요?**
타임아웃은 상대가 요청을 받아 처리했는지 **알 수 없는** 유일한 경우입니다. 우리는 이미 `FAILED`로 확정했으므로 상대에 지출이 남아 있으면 불일치입니다. 4xx·5xx는 상대가 "처리 안 함"을 응답으로 알려 준 것이라 되돌릴 게 없습니다.

**Q. 같은 결제에 승인 요청이 동시에 3개 오면?**
`SELECT ... FOR UPDATE`로 결제 행을 잠가 직렬화합니다. 첫 요청만 X1을 보내고 나머지는 `APPROVED`를 보고 409. 통합 테스트로 X1 1회·차감 1번을 확인했고, `@Lock`을 일부러 제거하면 테스트가 실패하는 것도 확인했습니다.

**Q. 낙관적 락 말고 비관적 락을 쓴 이유는?**
낙관적 락은 충돌을 커밋 시점에 알려 주는데, 그때는 이미 외부 서버로 X1이 나간 뒤라 되돌릴 수 없습니다. 외부 호출 전에 직렬화해야 해서 비관적 락을 썼습니다.

**Q. 데드락은 어떻게 막았나요?**
결제 → 통장 순서로 항상 같은 순서로 잠급니다. 승인과 취소가 순서를 달리하면 서로를 기다리는 데드락이 가능합니다.

**Q. `cancel`에 `noRollbackFor`를 건 이유는?**
X2 실패로 502 예외를 던지면 기본 롤백으로 "실패 호출 기록"까지 사라집니다. 이 경로에선 결제·잔액을 바꾸지 않으므로 커밋해도 안전해 롤백 대상에서 뺐습니다. 단 `BusinessException` 전체라 범위가 넓다는 한계는 인지하고 있습니다.

**Q. 외부 호출을 트랜잭션 안에서 하는 게 문제 아닌가요?**
맞습니다. 커넥션·락을 최대 ~10초 점유합니다. 하지만 이 구조가 중복 승인을 막고 코드를 단순하게 합니다. 모의 서버 규모에선 이득이 크다고 판단해 의도적으로 두었고, 개선안(`PROCESSING` 상태 분리)과 그 비용(복구 작업)까지 문서화했습니다. 부하 테스트로 실측하진 않았습니다.

**Q. X1 성공 후 DB 저장이 실패하면요?**
트랜잭션이 롤백돼 결제는 `PENDING`으로 남고 우리 서버엔 지출이 남아 불일치합니다. 통합 테스트로 이 현상을 재현해 두었고, 고치려면 보상 X2가 필요합니다.

**Q. 왜 H2 대신 Testcontainers?**
MySQL 전용 스키마(CHECK 정규식, 콜레이션)와 `FOR UPDATE` 동작을 H2는 보장하지 못합니다. 실제 DB를 매번 깨끗하게 띄워 실제 `schema.sql`을 적용합니다.

**Q. Mockito 단위 테스트가 80개나 있는데 통합 테스트가 왜 또 필요한가요?**
Repository를 가짜로 바꾸면 락·트랜잭션 경계·SQL을 검증하지 못합니다. 서로 보완 관계입니다.

**Q. 상태 전이 규칙을 왜 엔티티에 넣었나요?**
서비스에 두면 `if`를 빠뜨리는 곳이 생기지만, 엔티티 메서드는 우회할 수 없어 어디서 호출해도 불변식이 유지됩니다. DB CHECK 제약이 한 번 더 막습니다.

**Q. `REJECTED`와 `FAILED`의 차이는?**
`REJECTED`는 결제사가 내린 결정(잔액 부족·수동 거절)이고 X1을 보내지 않습니다. `FAILED`는 승인하려 했으나 우리 서버와의 통신이 실패한 것입니다.

**Q. 연결 시간 초과를 `UNREACHABLE`로 판단하는 근거는? 문자열 비교 아닌가요?**
맞습니다. JDK가 연결/읽기 시간 초과를 같은 예외 타입으로 던져 메시지("connect")로 구분합니다. 틀려서 `TIMEOUT`으로 떨어지면 망취소를 보내는 **안전한 방향**으로 실패하도록 설계했습니다. 다만 실제 JDK 메시지는 코드 기준이며 이 환경에서 직접 확인하진 않았습니다.

**Q. 개선한다면 가장 먼저 무엇을?**
(1) `PROCESSING` 상태 도입으로 트랜잭션과 외부 호출 분리 + 복구 작업, (2) CI에 통합 테스트 추가, (3) `noRollbackFor`를 전용 예외로 좁히기.

---

## 15. 공부 순서 추천

1. **큰 그림**: `README_mockpay.md` §1의 흐름도 → 이 문서 §2~3
2. **데이터**: `DB/schema.sql` 읽기 → 이 문서 §4 (CHECK·UNIQUE가 어떤 버그를 막는지 하나씩 짚기)
3. **도메인 규칙**: `Payment.java`, `Account.java` (상태 전이·불변식)
4. **핵심 흐름**: `PaymentService.approve` → `applyApproved`/`applyFailed` → `netCancel` → `cancel`
5. **외부 호출**: `MerchantClient` → `MerchantResponse` → `RestClientConfig`
6. **동시성**: `PaymentRepository`(`@Lock`) → `PaymentLockAndRollbackIntegrationTest`
7. **오류 처리**: `ErrorCode` → `GlobalExceptionHandler`
8. **직접 돌려 보기**: `stub` 프로필로 `STUB_TIMEOUT`, `STUB_REJECT` 등 가맹점명을 바꿔 가며 승인 → `mock_delivery` 테이블 확인
   ```bash
   ./gradlew bootRun --args='--spring.profiles.active=stub'   # MERCHANT_BASE_URL=http://localhost:8081
   ```
9. **트러블슈팅 읽기**: `TROUBLESHOOTING.md`의 #7(연결 실패), #5·#6(한계), #9(통합 테스트)

### 직접 해 보면 좋은 실험
- `@Lock`을 지우고 `integrationTest`를 돌려 동시 승인 테스트가 실패하는 걸 확인
- `cancel`의 `noRollbackFor`를 지우고 어떤 테스트가 깨지는지 확인
- `STUB_TIMEOUT`으로 승인 후 `mock_delivery`에 두 줄(`APPROVE` 실패 + `NET_CANCEL` 성공)이 생기는지 확인
- 우리 서버(8080)를 끄고 승인해서 `MERCHANT_UNREACHABLE`과 망취소 없음을 확인
- 잔액과 같은 금액으로 승인해(경계값) `canPay`가 `>=`인지 확인

---

## 16. API별 흐름도

> 표기: `🔒` = 행 잠금(`FOR UPDATE`), `➜` = 호출, `✗` = 예외(→ `GlobalExceptionHandler`가 오류 응답으로 변환), `[TX]` = 트랜잭션 구간.
> 모든 API 공통 앞단: 경로 변수 `@Pattern`·본문 `@Valid` 검증 실패 → **400 `VALIDATION_ERROR`** (서비스까지 가지 않음).

### M1 통장 만들기 — `POST /mock-pay/accounts` → 201

```
요청 {ownerName, bankname?}
  │  @Valid : ownerName 필수·30자 이하, bankname 30자 이하   ✗ 400
  ▼
AccountController.open
  ▼
AccountService.open                                          [TX]
  ├ bankName = bankname이 비었으면 "모의은행", 아니면 strip()
  ├ FintechUseNumGenerator.generate()
  │    └ 24자리 난수 → existsByFintechUseNum? → 겹치면 재시도(최대 5회)  ✗ 5회 실패 시 500
  ├ Account.open(번호, 예금주.strip(), 은행, now)   (잔액 0, ACTIVE)
  └ accountRepository.save
  ▼
AccountResponse {fintechUseNum, ownerName, bankName, balance, createdAt(+09:00)}
```
- 주의: 요청 필드명은 `bankname`(소문자 n)입니다. 응답은 `bankName`입니다. (`AccountCreateRequest`)

### M8 통장 조회 — `GET /mock-pay/accounts/{fintechUseNum}` → 200

```
경로 변수 @Pattern(\d{24})                                    ✗ 400
  ▼
AccountService.find                                          [TX readOnly]
  └ findByFintechUseNum  ── 없음 ✗ 404 ACCOUNT_NOT_FOUND
  ▼
AccountResponse (M1과 동일)
```
- 쓰임: 우리 서버가 통장 연결(L1) 때 "이 번호가 실제로 있는지" 확인.

### M7 입금 — `POST /mock-pay/accounts/{fintechUseNum}/deposits` → 201

```
@Pattern(24자리), body {amount}  1~10,000,000                 ✗ 400
  ▼
AccountService.deposit                                       [TX]
  ├ 🔒 findByFintechUseNumForUpdate ── 없음 ✗ 404 ACCOUNT_NOT_FOUND
  ├ account.deposit(amount)           (0 이하면 IllegalArgumentException)
  ├ Ledger.deposit(account, amount, balanceAfter, now)  저장   (DEPOSIT, +, payment_id NULL)
  └ 커밋 시 balance 변경 반영 (더티 체킹)
  ▼
DepositResponse {fintechUseNum, amount, balance(입금 후), depositedAt}
```
- 🔒를 거는 이유: 동시 입금의 lost update 방지.

### M2 결제 만들기 — `POST /mock-pay/accounts/{fintechUseNum}/payments` → 201

```
@Pattern(24자리), body {amount 1~1천만, merchantName ≤100, merchantCategoryCode \d{4}, paidAt}  ✗ 400
  ▼
PaymentService.create                                        [TX]
  ├ findByFintechUseNum ── 없음 ✗ 404 ACCOUNT_NOT_FOUND      (잠금 없음: 잔액을 안 바꿈)
  ├ paidAt: OffsetDateTime → Asia/Seoul LocalDateTime, 초 단위 절삭
  ├ TransactionIdGenerator.generate()   tx_yyyyMMdd_XXXXXXXX (중복 시 재시도 5회)
  ├ Payment.create(...)                 status = PENDING
  └ save
  ▼
PaymentResponse {transactionId, fintechUseNum, amount, merchantName, merchantCategoryCode, paidAt, status=PENDING, rejectReason=null, failureReason=null}
```
- 이 시점에는 **돈도 안 움직이고 우리 서버로도 아무것도 안 나갑니다.** 승인(M3)해야 움직입니다.

### M4 결제 거절 — `POST /mock-pay/payments/{transactionId}/reject` → 200

```
@Pattern(tx_\d{8}_[A-Z0-9]{8})                               ✗ 400
  ▼
PaymentService.reject                                        [TX]
  ├ 🔒 findByTransactionIdForUpdate ── 없음 ✗ 404 PAYMENT_NOT_FOUND
  ├ payment.reject(MANUAL, now)
  │     └ requireStatus(PENDING)  아니면 ✗ 409 INVALID_PAYMENT_STATUS
  └ (X1 전송 없음, 잔액 변화 없음)
  ▼
PaymentResponse (status=REJECTED, rejectReason=MANUAL)
```

### M3 결제 승인 — `POST /mock-pay/payments/{transactionId}/approve` → 200 (가장 복잡)

```
@Pattern(거래 ID 형식)                                        ✗ 400
  ▼
PaymentService.approve                                       [TX 시작 ─────────────────────────┐
  ① 🔒 결제 조회 ── 없음 ✗ 404                                                                 │
     PENDING 아님 ✗ 409 (X1 안 보냄)                                                           │
  ② 🔒 통장 조회 (결제 → 통장 순서)                                                             │
  ③ canPay(amount)?                                                                           │
        NO  ─▶ payment.reject(INSUFFICIENT_BALANCE) ─▶ 200 REJECTED (X1 안 보냄) ─▶ 커밋 ─┐   │
        YES ▼                                                                              │   │
  ④ MerchantClient.sendApproved(X1)  ➜ 우리 서버 POST /api/external/payments               │   │
        │   (이 동안 ①②의 잠금 유지)                                                         │   │
        ▼                                                                                  │   │
  ⑤ 응답 분류 (MerchantResponse)                                                           │   │
     ┌ 2xx ─▶ applyApproved                                                                │   │
     │         account.withdraw → payment.approve → Ledger(PAYMENT, 음수) 저장              │   │
     │         → Delivery.success(APPROVE, USER) 저장                                      │   │
     │                                                                                     │   │
     ├ 4xx ─▶ applyFailed : payment.fail(MERCHANT_REJECTED) + Delivery.failure              │   │
     ├ 5xx ─▶ applyFailed : payment.fail(MERCHANT_ERROR)    + Delivery.failure              │   │
     ├ 연결 실패 ▶ applyFailed : payment.fail(MERCHANT_UNREACHABLE) + Delivery.failure(응답시각 null)
     └ 응답 시간 초과 ▶ applyFailed : payment.fail(MERCHANT_TIMEOUT) + Delivery.failure(응답시각 null)
                         └ netCancel : MerchantClient.sendCanceled(X2) 1회 ➜ 우리 서버
                              ├ 2xx(CANCELED / NOT_RECORDED) → Delivery.success(CANCEL, NET_CANCEL)
                              └ 실패 → Delivery.failure(CANCEL, NET_CANCEL) + 경고 로그 (재시도 ✗)
  ▼                                                                                              │
  return PaymentResponse                                                          [TX 커밋 ◀─────┘
```

응답 결과 요약

| 결과 | HTTP | status | 잔액 | 원장 | 호출 기록(`mock_delivery`) |
|:---|:---:|:---|:---|:---|:---|
| 2xx | 200 | `APPROVED` | 차감 | `PAYMENT` 1줄 | `APPROVE` SUCCESS 1줄 |
| 4xx / 5xx | 200 | `FAILED` | 그대로 | 없음 | `APPROVE` FAILED 1줄 |
| 연결 실패 | 200 | `FAILED(UNREACHABLE)` | 그대로 | 없음 | `APPROVE` FAILED 1줄 (응답 시각 NULL) |
| 응답 시간 초과 | 200 | `FAILED(TIMEOUT)` | 그대로 | 없음 | `APPROVE` FAILED + `CANCEL`(`NET_CANCEL`) 2줄 |
| 잔액 부족 | 200 | `REJECTED(INSUFFICIENT_BALANCE)` | 그대로 | 없음 | 없음 |
| `PENDING` 아님 | 409 | — | — | — | — |

- ⚠ X1이 나간 뒤 DB 반영이 실패하면 전부 롤백되지만 X1은 이미 나간 상태입니다 (§13 한계).

### M5 결제 취소 — `POST /mock-pay/payments/{transactionId}/cancel` → 200 / 502

```
@Pattern(거래 ID 형식)                                        ✗ 400
  ▼
PaymentService.cancel          [TX, noRollbackFor = BusinessException]
  ① 🔒 결제 조회 ── 없음 ✗ 404
     APPROVED 아님 ✗ 409 (X2 안 보냄)
  ② 🔒 통장 조회 (결제 → 통장, 승인과 같은 순서)
  ③ MerchantClient.sendCanceled(X2) ➜ POST /api/external/payments/{txId}/cancel (본문 없음)
        ┌ 2xx ─▶ payment.cancel(now)  → status=CANCELED
        │        account.deposit(amount) (환불) → Ledger(REFUND, 양수)
        │        Delivery.success(CANCEL, USER)  ─▶ 200 PaymentResponse(CANCELED)
        │
        └ 4xx/5xx/타임아웃/연결실패
                 ─▶ Delivery.failure(CANCEL, USER) 저장
                 ─▶ throw BusinessException(CANCEL_NOT_DELIVERED) ─▶ 502
                    (noRollbackFor 덕분에 호출 기록은 커밋, 결제는 APPROVED·잔액 그대로)
```

### M6 결제 내역 — `GET /mock-pay/accounts/{fintechUseNum}/payments?from=&to=&page=&size=` → 200

```
@Pattern(24자리), from·to 필수(ISO 날짜)                       ✗ 400  (형식 오류·누락도 400)
  ▼
PaymentService.getHistory                                    [TX readOnly]
  ├ from > to ✗ 400
  ├ findByFintechUseNum ── 없음 ✗ 404
  ├ start = from 00:00,  end = (to + 1일) 00:00
  ├ PageRequest.of(page, size)   ← 클라이언트의 sort는 버림
  └ paymentRepository.findHistory(account, start, end, pageOnly)
        where paidAt >= start and paidAt < end
        order by paidAt desc, id desc
  ▼
PageResponse {content[], page, size, totalElements, totalPages}   (size 기본 20, 최대 50)
```

### X1 / X2 — mock-pay가 우리 서버로 보내는 요청

```
X1  POST {baseUrl}/api/external/payments
    Header  X-API-KEY, Content-Type: application/json
    Body    {transactionId, fintechUseNum, amount, merchantName, merchantCategoryCode, paidAt("…+09:00")}

X2  POST {baseUrl}/api/external/payments/{transactionId}/cancel
    Header  X-API-KEY            (본문·Content-Type 없음)
```
- 응답 본문의 `result`(2xx) 또는 `code`(4xx·5xx)가 `mock_delivery.result`에 저장됩니다.

### 한 결제의 전체 생애 (예시 시나리오)

```
M1 통장 생성 → M7 입금 50,000 → M2 결제 9,000 (PENDING)
   → M3 승인 : X1 200 RECORDED → APPROVED, 잔액 41,000
        ledger: DEPOSIT +50,000(잔액 50,000) / PAYMENT -9,000(잔액 41,000)
        delivery: APPROVE SUCCESS
   → M5 취소 : X2 200 CANCELED → CANCELED, 잔액 50,000
        ledger: REFUND +9,000(잔액 50,000)
        delivery: CANCEL SUCCESS (USER)
```

---

## 17. 클래스별 코드 설명

> 클래스마다 **역할 / 핵심 메서드 / 눈여겨볼 점**을 정리했습니다. 파일 경로는 `src/main/java/com/kdt/mock_pay/` 기준입니다.

### 17.1 진입점·설정

| 클래스 | 역할과 포인트 |
|:---|:---|
| `MockPayApplication` | `@SpringBootApplication` 진입점. `main`에서 **JVM 기본 시간대를 `Asia/Seoul`로 고정**해 서버가 UTC로 떠도 날짜 경계(M6의 `from 00:00`)가 밀리지 않게 함 |
| `global/Config/ClockConfig` | `Clock` 빈(`Clock.system(SEOUL)`) 등록, `SEOUL` 상수 보관. 서비스가 `LocalDateTime.now()` 대신 이 `Clock`을 주입받아 **테스트에서 시각 고정** 가능 |
| `Client/MerchantProperties` | `@ConfigurationProperties("mock-pay.merchant")` record. `baseUrl`, `apiKey`, `connectTimeout`(3s), `readTimeout`(5s). 설정값을 타입 안전하게 바인딩 |
| `Client/RestClientConfig` | 우리 서버 호출용 `RestClient` 빈. `SimpleClientHttpRequestFactory`로 타임아웃 설정, **모든 요청에 `X-API-KEY` 기본 헤더**, 요청 인터셉터로 전송 직전 로그(API 키는 미출력) |

### 17.2 Account 패키지

**`Account/Controller/AccountController`** — `@RequestMapping("/mock-pay/accounts")`
- `open`(M1, 201), `get`(M8), `deposit`(M7, 201). 로직 없이 검증(`@Valid`, `@Pattern`) 후 서비스에 위임하는 **얇은 컨트롤러**.

**`Account/Service/AccountService`**
- `open`: 은행 이름 기본값 처리 → 번호 생성 → `Account.open` → 저장. `@Transactional`
- `find`: 조회 후 404 처리. `@Transactional(readOnly = true)`
- `deposit`: **행 잠금 조회** → `account.deposit` → `Ledger.deposit` 저장 → 응답. 응답의 `balance`는 입금 **후** 잔액
- 포인트: 엔티티 변경은 별도 `save` 없이 **더티 체킹**으로 커밋 시 반영(영속 상태이므로)

**`Account/Service/FintechUseNumGenerator`** (`@Component`)
- `ThreadLocalRandom`으로 숫자 24자리 생성, `existsByFintechUseNum`으로 중복 확인, 최대 5회, 모두 겹치면 `IllegalStateException`(→ 500).
- 포인트: exists 확인과 save 사이 경쟁은 이론상 가능하나 **DB UNIQUE가 최종 방어**.

**`Account/Entity/Account`** (`mock_account`)
- 필드: `fintechUseNum`(CHAR 24), `ownerName`, `bankName`, `balance`(long), `status`(`ACTIVE`/`CLOSED`), `createdAt`
- `open(...)`: 정적 팩토리, 잔액 0·`ACTIVE`로 시작
- `canPay(amount)`: `balance >= amount` (잔액과 같으면 승인 — 경계값 테스트 있음)
- `deposit(amount)`: 0 이하면 `IllegalArgumentException`, 잔액 증가 후 **증가된 잔액 반환**
- `withdraw(amount)`: 0 이하 또는 잔액 초과면 예외, 차감 후 잔액 반환
- 포인트: `@JdbcTypeCode(SqlTypes.CHAR)`는 스키마의 `CHAR(24)`와 `validate`가 일치하도록, `@Enumerated(STRING)`+`VARCHAR`도 같은 이유. **setter 없음** — 상태는 의미 있는 메서드로만 변경.

**`Account/Entity/Ledger`** (`mock_ledger`)
- 정적 팩토리 3개: `deposit`(결제 없음, `+`), `payment`(`-amount`), `refund`(`+amount`). 모두 `balanceAfter`와 시각을 받아 기록.
- 포인트: 출금을 **음수로** 저장해 `SUM(amount)`이 잔액 변화와 맞음. `Payment`와는 `LAZY` 다대일(입금은 null).

**`Account/Entity/AccountStatus`, `LedgerEntryType`** — enum. `ACTIVE/CLOSED`, `DEPOSIT/PAYMENT/REFUND`.

**`Account/Repository/AccountRepository`**
- `findByFintechUseNum`(일반 조회), `existsByFintechUseNum`(번호 중복 확인)
- `findByIdForUpdate`, `findByFintechUseNumForUpdate`: `@Lock(PESSIMISTIC_WRITE)` + JPQL → `SELECT ... FOR UPDATE`. 잔액을 바꾸는 흐름 전용.

**`Account/Repository/LedgerRepository`** — 기본 `JpaRepository`만. 조회 쿼리는 아직 없음(원장 조회 API 없음).

**`Account/dto/*`** — 모두 `record`.
- `AccountCreateRequest(ownerName, bankname)`: 검증 어노테이션 포함 (`bankname` 소문자 주의)
- `AccountResponse.from(Account)`: 엔티티 → 응답, 시각은 `DateTimes.toOffset`으로 `+09:00` 변환
- `DepositRequest(Long amount)`: 1~10,000,000. `Long`(래퍼)이라 `@NotNull`로 누락 감지
- `DepositResponse`: 입금 결과(번호·금액·입금 후 잔액·시각)

### 17.3 Payment 패키지

**`Payment/Controller/PaymentController`** — `@RequestMapping("/mock-pay")`
- M2(201), M3, M4, M5, M6. 거래 ID는 `tx_\d{8}_[A-Z0-9]{8}`, 번호는 `\d{24}` 패턴 검증.
- M6의 `Pageable`은 Spring이 `page`·`size`로 자동 바인딩(`application.yml`에서 기본 20/최대 50). `from`/`to`는 `@DateTimeFormat(ISO.DATE)`.
- 포인트: 승인은 실패·거절이어도 **200**을 반환하는 설계를 주석으로 명시.

**`Payment/Service/PaymentService`** — 이 프로젝트의 중심
- 의존: `AccountRepository`, `PaymentRepository`, `LedgerRepository`, `DeliveryRepository`, `TransactionIdGenerator`, `MerchantClient`, `Clock`
- 공개 메서드: `create`(M2), `reject`(M4), `approve`(M3), `cancel`(M5), `getHistory`(M6)
- 비공개 메서드: `applyApproved`(성공 반영), `applyFailed`(실패 반영 + 타임아웃이면 망취소), `netCancel`(X2 1회)
- 포인트: **서비스는 "순서 조율"만** 하고, 상태 규칙은 `Payment`, 분류는 `MerchantResponse`, 통신은 `MerchantClient`가 담당 (책임 분리). `requestedAt`/`respondedAt`을 따로 재서 호출 기록에 남김.

**`Payment/Service/TransactionIdGenerator`** (`@Component`)
- 접두 `tx_yyyyMMdd_`(주입된 `Clock` 기준) + 8자리 랜덤. 헷갈리는 문자(`0 O 1 I`)를 뺀 32개 문자 집합. `existsByTransactionId`로 중복 확인, 5회 실패 시 예외.
- 참고: 예외 메시지에 오타("만들지 못했습니ㅏ")가 있음 — 동작엔 영향 없는 정리 대상.

**`Payment/Entity/Payment`** (`mock_payment`)
- 상태 전이 메서드: `approve`(PENDING→APPROVED), `fail`(PENDING→FAILED), `reject`(PENDING→REJECTED), `cancel`(APPROVED→CANCELED)
- `requireStatus(expected)`: 현재 상태가 다르면 `BusinessException(INVALID_PAYMENT_STATUS)` → 409
- `isPending()`, `isApproved()`: 서비스가 외부 호출 **이전에** 상태를 확인하는 용도
- 포인트: 전이마다 `updatedAt` 갱신, 상태에 맞는 시각·사유만 채움 → DB `ck_mock_payment_state`와 일치해야 저장됨. `Account`와 `LAZY` 다대일.

**`Payment/Entity/Delivery`** (`mock_delivery`)
- `success(...)`(2xx), `failure(...)`(4xx·5xx 또는 타임아웃·연결 실패). `httpCode`·`respondedAt`은 응답이 없으면 null.
- 필드 의미: `eventType`(`APPROVE`=X1/`CANCEL`=X2), `triggerType`(`USER`/`NET_CANCEL`), `status`(`SUCCESS`/`FAILED`), `errorType`(`FailureReason`), `result`(우리 서버의 `result`/`code`)

**Enum들**

| enum | 값 |
|:---|:---|
| `PaymentStatus` | PENDING, APPROVED, REJECTED, FAILED, CANCELED |
| `RejectReason` | INSUFFICIENT_BALANCE, MANUAL |
| `FailureReason` | MERCHANT_TIMEOUT(망취소 대상), MERCHANT_UNREACHABLE(망취소 안 함), MERCHANT_REJECTED(4xx), MERCHANT_ERROR(5xx) |
| `DeliveryEventType` | APPROVE(X1), CANCEL(X2) |
| `DeliveryTrigger` | USER, NET_CANCEL |
| `DeliveryStatus` | SUCCESS, FAILED |

**`Payment/Repository/PaymentRepository`**
- `findByTransactionIdForUpdate`: 🔒 승인·거절·취소에서 사용 (`PESSIMISTIC_WRITE`)
- `findHistory`: JPQL, 통장·시각 범위 필터, `order by paidAt desc, id desc`, `Page` 반환
- `existsByTransactionId`: ID 중복 확인용
- 참고: `findByTransactionId`(잠금 없음)는 현재 main 코드에서 호출하는 곳이 없습니다(검색으로 확인).

**`Payment/Repository/DeliveryRepository`** — `findByPaymentOrderByIdAsc`(결제별 호출 이력)가 정의돼 있으나 main 코드에서는 쓰지 않음(검색 확인). 호출 기록은 현재 `.http`/DB로 확인하는 용도.

**`Payment/dto/*`**
- `PaymentCreateRequest`: 금액(1~1천만)·가맹점명(≤100)·업종코드(4자리)·`paidAt`(`OffsetDateTime`) 검증
- `PaymentResponse.from(Payment)`: 상태·사유 포함, 시각은 `+09:00`

### 17.4 Client 패키지 (우리 서버 호출)

**`Client/MerchantClient`** (`@Component`)
- `sendApproved(payload)`(X1), `sendCanceled(txId)`(X2) → 공통 `execute`
- `execute`: `exchange`로 호출해 상태 코드·본문을 `MerchantResponse`로 변환. `ResourceAccessException`이면 `isConnectFailure`로 `unreachable()`/`timeout()` 분기. 그 외 `RestClientException`은 500 응답으로 취급.
- `isConnectFailure`: **원인 예외 체인을 따라가며** `ConnectException`·`UnknownHostException`·`NoRouteToHostException`·메시지에 "connect"가 든 `SocketTimeoutException`이면 true. 자기 자신을 원인으로 가리키는 순환(`t.getCause() == t`)도 방어.
- `readBody`: 본문 파싱 실패는 `null`로 삼켜 상태 코드만으로 동작.

**`Client/dto/MerchantResponse`** (record: `httpCode`, `result`, `failureReason`)
- `of(httpCode, body)`: 2xx→성공, 4xx→`MERCHANT_REJECTED`, 그 외→`MERCHANT_ERROR`. `result`는 `body.result` 우선, 없으면 `body.code`.
- `timeout()`, `unreachable()`: `httpCode`·`result` null
- `hasResponse()`(= `httpCode != null`), `isSuccess()`, `isTimeout()`: 서비스가 분기하는 기준

**`Client/dto/ApprovedPaymentPayload`**: X1 본문. `from(Payment)`에서 `paidAt`을 `+09:00` 포함 ISO 문자열로 변환(승인 시각이 아니라 **결제 시각**).

**`Client/dto/MerchantResponseBody`**: 우리 서버 응답 본문(`result` 또는 `code`).

### 17.5 Stub

**`Stub/StubMerchantController`** (`@Profile("stub")`) — 가짜 우리 서버
- 같은 경로(`/api/external/payments`)로 X1·X2를 받고 `X-API-KEY`를 검사(틀리면 401).
- **가맹점명으로 시나리오 선택**: `STUB_TIMEOUT`(6초 지연 후 기록), `STUB_REJECT`(400), `STUB_ERROR`(500), `STUB_CANCEL_ENDED`(X2 409), `STUB_CANCEL_ERROR`(X2 500), 그 외 정상.
- 상태 기억: `recorded`/`canceled`/`merchantByTx` 집합(`ConcurrentHashMap`). X2는 기록 있으면 `CANCELED`, 이미 취소면 `DUPLICATE`, 없으면 `NOT_RECORDED`. 서버 재시작 시 초기화.
- 참고: import가 중복되어 있음(동작 무관, 정리 대상).

### 17.6 global 패키지

| 클래스 | 역할과 포인트 |
|:---|:---|
| `global/Error/ErrorCode` | enum. `HttpStatus` + 고정 메시지. 404 3종은 메시지를 같게 두어 통장/결제 존재 여부를 문구로 구분하지 않음(코드는 구분) |
| `global/Error/BusinessException` | `RuntimeException`. `ErrorCode`를 들고 있어 서비스가 `throw new BusinessException(코드)`로 규칙 위반 표현. 체크 예외가 아니라 `throws` 선언 불필요 (롤백도 기본 적용) |
| `global/Error/ErrorResponse` | record `{code, message, fieldErrors}`. 컴팩트 생성자에서 `fieldErrors`를 null이면 빈 맵, 아니면 **순서 유지 + 수정 불가 복사본**으로 저장 |
| `global/Error/GlobalExceptionHandler` | `@RestControllerAdvice`. 예외 종류별 핸들러로 모두 같은 `ErrorResponse` 형식 반환 (§10.1). 마지막 `Exception` 핸들러가 500 + 로그 |
| `global/Util/DateTimes` | `now(Clock)`(초 절삭), `toOffset(LocalDateTime)`(서울 `+09:00`). 인스턴스화 방지 private 생성자 |
| `global/Util/PageResponse` | `Page<T>` → `{content, page, size, totalElements, totalPages}`. Spring의 `Page`를 그대로 노출하지 않아 응답 형식을 고정 |

### 17.7 리소스·기타

| 파일 | 설명 |
|:---|:---|
| `resources/application.yml` | 포트 8081, DB(`.env` 값), `ddl-auto: validate`, `open-in-view: false`, 서울 시간대, 페이지 크기(20/50), 우리 서버 주소·API 키·타임아웃 |
| `resources/static/index.html` | 웹 콘솔(약 280줄 정적 HTML). `fetch`로 mock-pay 자신의 API만 호출 |
| `httpTest/*.http` | IntelliJ HTTP Client 요청 모음 (기본 API, 오류 응답, 우리 서버 연동 시나리오) |
| `DB/schema.sql` | 테이블 DDL. Docker 최초 기동 시 자동 실행, 통합 테스트에서도 그대로 적용 |
| `docker-compose.yml` | 전용 MySQL 8.4(포트 3308), 서울 시간대, utf8mb4 설정, `./db`를 init 스크립트 폴더로 마운트 (폴더명 대소문자 주의) |
| `build.gradle` | `test`(통합 제외), `integrationTest`(통합만) 두 태스크, Testcontainers 의존성 |

### 17.8 테스트 클래스

| 클래스 | 유형 | 보는 것 |
|:---|:---|:---|
| `PaymentTest` / `AccountTest` | 순수 단위 | 상태 전이 규칙 / 입출금·`canPay` |
| `MerchantResponseTest` | 순수 단위 | HTTP 코드 → 실패 사유 분류 |
| `MerchantClientTest` | `MockRestServiceServer` | X1·X2 요청 형식, 예외 분류 |
| `PaymentServiceTest` / `AccountServiceTest` | Mockito | 서비스 분기 로직 |
| `AccountControllerTest` / `PaymentControllerTest` | `@WebMvcTest` | 입력 검증·오류 매핑 |
| `support/IntegrationTestSupport` | 통합 공통 부모 | MySQL 컨테이너 기동 + `schema.sql` 적용, `MerchantClient`만 `@MockitoBean`, 테스트 전 DB 비우기, 데이터 도우미 |
| `PaymentHistoryIntegrationTest` | 통합 | `findHistory` 경계·정렬·페이지, 원장 UNIQUE |
| `PaymentLockAndRollbackIntegrationTest` | 통합 | 행 잠금, 롤백·커밋 경계 |
| `MockPayApplicationTests` | 통합 | 컨텍스트 로드·스키마 일치 |
