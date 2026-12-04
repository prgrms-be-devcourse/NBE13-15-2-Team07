# 팀 웹 + Mock_Pay 연동 테스트 가이드

카카오 로그인 → 팀 웹(static) → Mock_Pay 결제(승인/취소/거절)가 이어지는지 로컬에서 테스트하는 방법입니다.
**무엇을 추가하고, 무엇을 설정하고, 어떤 순서로 테스트하는지**를 정리했습니다.

## 0. 구성과 접속 주소

| 구성 | 주소/포트 | 비고 |
|------|-----------|------|
| 팀 서버 + 팀 웹 | `http://127.0.0.1:8080` | 반드시 **127.0.0.1**로 접속 |
| Mock_Pay 서버 + 콘솔 | `http://127.0.0.1:8081` | 가짜 결제사. 콘솔(웹)에서 계좌/결제 조작 |
| 팀 MySQL (`kdt_project2`) | 3306 (docker `kdt-mysql`) | 실제 접속 URL은 `.env`의 `spring.datasource.url` |
| Mock_Pay MySQL (`mock_pay`) | 3308 (docker `Mock_pay`) | |
| Redis | 6379 | 팀 서버가 결제 중복 방지에 사용 |

> `localhost`와 `127.0.0.1`은 카카오가 서로 다른 주소로 봅니다. 브라우저도 팀 웹도 **127.0.0.1** 하나로 통일하세요.

## 1. 준비해야 할 것 한눈에 보기

| # | 할 일 | 어디에 | 필수 |
|---|-------|--------|:---:|
| 1 | `SecurityConfig.java`에 정적 웹 허용 1줄 추가 | 코드 | O |
| 2 | `.env`에 카카오 secret과 리다이렉트 설정 추가 | 각자 로컬 `.env` (gitignore) | O |
| 3 | 카카오 콘솔 Redirect URI 등록 | 카카오 개발자 콘솔 | O |
| 4 | `PAYMENT_API_KEY`를 팀 서버와 Mock_Pay `.env`에 같은 값으로 | 양쪽 `.env` | O |
| 5 | 진행 중인 방 + 더미 데이터 넣기 (`seed.sql`) | 팀 개발 DB | O |
| 6 | Mock_Pay에서 테스트 계좌 발급 + 입금 | Mock_Pay 콘솔 | O |

## 2. 코드 추가: `SecurityConfig.java`

파일: `src/main/java/com/kdt/nbe13152team07/global/security/SecurityConfig.java`

`/api/**`를 담당하는 `@Order(2)` 체인의 `authorizeHttpRequests` 안에서, `/error` permitAll 바로 아래에 추가합니다.

```java
.requestMatchers("/error").permitAll()
// 정적 웹 페이지와 리소스 (GET만 공개)
.requestMatchers(HttpMethod.GET, "/", "/*.html", "/css/**", "/js/**", "/images/**", "/favicon.ico").permitAll()
// 토큰 재발급 ...
```

- 이유: 체인 끝이 `.anyRequest().authenticated()`라서, 이 줄이 없으면 `/`, `/login.html`, `/css/**` 등 정적 웹이 전부 401이 되어 로그인 화면조차 열리지 않습니다.
- GET 정적 경로만 열며, 다른 보호 경로에는 영향이 없습니다.

## 3. 설정: `.env`

### 3-1. 팀 서버 `.env` (프로젝트 루트, gitignore 대상)

```properties
# 카카오
KAKAO_CLIENT_ID=<카카오 REST API 키>
KAKAO_CLIENT_SECRET=<카카오 콘솔의 Client Secret>
KAKAO_ADMIN_KEY=<카카오 Admin 키>

# 결제 서버(Mock_Pay)가 우리 서버를 호출할 때 쓰는 키 — Mock_Pay .env와 같은 값
PAYMENT_API_KEY=<임의의 값>

# 웹을 127.0.0.1:8080 한 곳에서 쓰기 위한 설정 (코드 기본값은 localhost:3000/oauth/callback 이라 정적 웹과 안 맞음)
FRONTEND_ORIGIN=http://127.0.0.1:8080
app.oauth2.success-redirect-uri=http://127.0.0.1:8080/auth-callback.html
app.oauth2.failure-redirect-uri=http://127.0.0.1:8080/login.html?error=failed
```

- `.env`는 `.properties` 형식이라 `app.oauth2.success-redirect-uri` 같은 점 표기 키로 `application.yaml`의 값을 덮어쓸 수 있습니다.
- 그 밖에 `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`(32바이트 이상), `spring.datasource.url` 등 기존 필수 값은 그대로 필요합니다.
- Client Secret은 채팅·문서·커밋에 남기지 말고 안전한 경로로 전달하세요.

### 3-2. Mock_Pay `.env` (`Mock_Pay/.env`)

```properties
DB_PORT=3308
DB_USERNAME=<DB 계정>
DB_PASSWORD=<DB 비밀번호>
PAYMENT_API_KEY=<팀 서버 .env와 같은 값>
MERCHANT_BASE_URL=http://localhost:8080
```

- 반대로 **우리 서버가 Mock_Pay를 부르는 주소**는 팀 서버 `.env`의 `MOCK_PAY_BASE_URL`(기본 `http://127.0.0.1:8081`)입니다. 통장 연결 때 "그 번호의 통장이 Mock_Pay에 있는지" 확인하므로, **연결 전에 Mock_Pay가 켜져 있어야 합니다.**
- `MERCHANT_BASE_URL`은 Mock_Pay 서버가 우리 서버를 호출하는 주소(서버끼리 통신)라서 브라우저 쿠키와 무관합니다. 그대로 두면 됩니다.

### 3-3. 카카오 개발자 콘솔

- Redirect URI에 `http://127.0.0.1:8080/login/oauth2/code/kakao` 등록 (글자 하나까지 같아야 함)
- Client Secret 사용 설정이 켜져 있어야 합니다.
- 동의 항목: 닉네임, 프로필 사진

## 4. 더미 데이터: `seed.sql`

결제는 **"진행 중인 방에 참여 중인 사용자"의 지출로만 기록**되고, 우리 서버는 **미래 시각 결제를 거부**합니다.
그래서 오늘 방을 새로 만들면(시작일이 내일) 테스트할 수 없고, **이미 시작된 방**이 필요합니다. 이를 `seed.sql`로 만듭니다.

| 테이블 | 추가되는 데이터 | 이유 |
|--------|-----------------|------|
| `room` | `mockpay-test` (초대코드 `MPTEST01`, 7일, 한도 10만 원, `IN_PROGRESS`, 시작일=오늘-2일, 종료일=오늘+4일) | 이미 시작된 방이어야 결제가 기록됨 |
| `users` | `dummyA`(`dummy_9001`), `dummyB`(`dummy_9002`) | 참여자 3명 구성 (인원/순위 화면 확인) |
| `participation` | dummyA, dummyB, **내 계정** → `mockpay-test` | 결제는 참여자에게만 기록 |
| `expense` | dummyA 12,000원(식비), dummyB 12,000원(식비)·30,000원(카페) | 순위/통계용 |

사용법:

1. 팀 웹에서 카카오 로그인을 한 번 해서 내 `users` 행을 만듭니다.
2. 내 `users.id`를 확인합니다.
   ```sql
   SELECT id, nickname FROM users ORDER BY id DESC LIMIT 5;
   ```
3. `seed.sql` 상단의 `SET @my_user_id = NULL;`을 `SET @my_user_id = <내 id>;`로 바꿉니다.
4. 실행합니다.
   ```bash
   docker exec -i kdt-mysql mysql -u<계정> -p<비번> kdt_project2 < seed.sql
   ```
- 날짜는 `CURDATE()` 기준으로 자동 계산되고, 여러 번 실행해도 이전 시드를 지우고 다시 만듭니다.
- 이미 다른 방에 `ACTIVE`로 참여 중인 계정은 한 방만 참여할 수 있으므로, 그 경우 먼저 해당 참여를 정리해야 합니다.

테스트가 끝나면 정리:

```sql
DELETE FROM room  WHERE title = 'mockpay-test';   -- participation, expense는 CASCADE로 같이 삭제
DELETE FROM users WHERE kakao_id IN ('dummy_9001', 'dummy_9002');
```

## 5. Mock_Pay 테스트 계좌 준비

Mock_Pay 콘솔(`http://127.0.0.1:8081`)에서:

1. **통장 만들기** (예금주 입력) → 24자리 핀테크이용번호가 생성되어 선택됨
2. **입금** (예: 100,000원)
3. 24자리 번호를 복사해 둠 (**번호 복사** 버튼)

> 콘솔은 계좌 목록을 브라우저에 저장합니다. 이미 발급한 번호는 "통장 번호 직접 추가"로 등록하세요.
>
> curl로 만들 때는 한글이 터미널 인코딩에서 깨져 400이 날 수 있으니 **영문 이름**을 쓰세요.
> ```bash
> curl -X POST http://127.0.0.1:8081/mock-pay/accounts -H 'Content-Type: application/json' \
>      -d '{"ownerName":"Tester","bankname":"MockBank"}'
> curl -X POST http://127.0.0.1:8081/mock-pay/accounts/<24자리>/deposits -H 'Content-Type: application/json' \
>      -d '{"amount":100000}'
> ```

## 6. 테스트 순서

### 6-1. 서버 기동

1. docker로 MySQL(팀/Mock_Pay)과 Redis 실행
2. 팀 서버 기동 (`./gradlew bootRun`, 루트에서 실행해야 `.env`를 읽음) → 8080
3. Mock_Pay 기동 → 8081
4. 확인: `http://127.0.0.1:8080/login.html`이 열리고, `http://127.0.0.1:8081/`이 열려야 함

### 6-2. 카카오 로그인 (팀 웹)

1. `http://127.0.0.1:8080/login.html` → **카카오로 로그인**
2. 카카오 동의 화면에서 동의 (본인이 직접 클릭)
3. `auth-callback.html`을 거쳐 `link.html`(결제 통장 연결)로 이동하면 성공
- 시작 경로 `/oauth2/authorization/kakao`가 302로 `kauth.kakao.com`으로 넘어가고, `redirect_uri`가 콘솔 등록값과 같아야 합니다.

### 6-3. 더미 데이터 넣기
- 이 시점에 4장의 `seed.sql`을 실행합니다 (로그인으로 내 `users.id`가 생긴 뒤).

### 6-4. 통장 연결 (팀 웹)
- `link.html`에 5장에서 발급한 24자리 번호 입력 → **연결하기** → `rooms.html`로 이동

### 6-5. 결제 연동 (Mock_Pay 콘솔 + 팀 웹을 나란히)

브라우저 탭 두 개: 탭 A = Mock_Pay 콘솔(8081), 탭 B = 팀 웹 `dashboard.html`(8080).

| 하는 일 | 기대 결과 |
|---------|-----------|
| A: 업종/금액/가맹점 입력 후 **만들고 바로 승인** | B 새로고침 시 지출 내역에 표시, 합계/남은 예산 갱신 |
| A: 같은 건 **취소** | B에서 해당 지출 제거, 합계 재계산 |
| A: **결제 만들기(PENDING)** 후 표에서 **거절** | `REJECTED / MANUAL`, B에는 표시 안 됨 |
| A: 잔액보다 큰 금액으로 승인 | `REJECTED / INSUFFICIENT_BALANCE` |
| A: 팀 웹에 연결하지 않은 통장으로 승인 | 우리 서버가 `IGNORED_NOT_LINKED` 응답 |
| A: 결제 시각을 미래로 설정하고 승인 | 우리 서버 400 → 결제 `FAILED / MERCHANT_REJECTED` |
| A: 이미 처리된 거래를 다시 승인/취소 | 409 `INVALID_PAYMENT_STATUS` |
| A: 진행 중인 방에 참여하지 않은 상태에서 승인 | `IGNORED_NO_ACTIVE_CHALLENGE` |

우리 서버로 전달된 결과(`result`)는 Mock_Pay DB에서 확인합니다.

```sql
-- Mock_Pay DB (docker 컨테이너 Mock_pay, DB mock_pay)
SELECT d.id, p.merchant_name, d.event_type, d.status, d.http_code, d.result
FROM mock_delivery d JOIN mock_payment p ON p.id = d.payment_id
ORDER BY d.id DESC LIMIT 5;
```

> 결제 시각(`paidAt`)은 **현재보다 미래면 안 됩니다**.
> 콘솔의 결제 시각 입력은 연도 칸에 `20270101`처럼 붙여 쓰면 `202701`년이 되어 Mock_Pay 쪽 검증에서 400이 납니다. 연도 `2027`을 입력한 뒤 방향키로 월 칸으로 넘어가세요.

### 6-6. 우리 서버 외부 API 직접 호출 (선택)

Mock_Pay 없이 우리 서버(`/api/external/payments`)만 점검할 때:

```bash
KEY=<PAYMENT_API_KEY>
curl -X POST http://127.0.0.1:8080/api/external/payments \
  -H "X-API-KEY: $KEY" -H 'Content-Type: application/json' \
  -d '{"transactionId":"tx_manual_1","fintechUseNum":"<24자리>","amount":2000,"merchantName":"Shop","merchantCategoryCode":"5812","paidAt":"2026-12-03T11:00:00+09:00"}'
```

| 호출 | 기대 결과 |
|------|-----------|
| 키 없음 / 틀린 키 | 401 `INVALID_API_KEY` |
| 올바른 키 + 빈 본문 | 400 `VALIDATION_ERROR` |
| 정상 요청 | `RECORDED` |
| 같은 `transactionId` 재전송 | `DUPLICATE` (같은 expenseId) |
| 연결 안 된 핀테크 번호 | `IGNORED_NOT_LINKED` |
| 미래 `paidAt` | 400 |
| 없는 거래 취소 (`/{txId}/cancel`) | `NOT_RECORDED` |

### 6-7. 통장 관리 (팀 웹)

| 하는 일 | 기대 결과 |
|---------|-----------|
| 이미 연결된 상태에서 `link.html` 열기 | 폼이 숨겨지고 "마이페이지에서 해제 후 변경" 안내 |
| 마이페이지 **연결 해제** | 연결 `REVOKED`, 진행 중 방에서 순위 제외, 이후 결제는 `IGNORED_NOT_LINKED` |
| 해제 후 23자리 입력 | "숫자 24자리를 입력해 주세요" |
| 해제 후 다른 사용자가 쓰는 번호 입력 | "다른 사용자가 연결한 통장입니다" |
| Mock_Pay에 없는 24자리 번호 입력 (임의 번호) | 404 `FINTECH_ACCOUNT_NOT_FOUND`, "모의 결제에 없는 통장 번호입니다…" 표시, 연결되지 않음 |
| Mock_Pay(8081)를 끈 채로 연결 시도 | 503 `PAYMENT_PROVIDER_UNAVAILABLE`, 연결되지 않음 (확인을 못 하면 연결시키지 않음) |
| 같은 번호로 재연결 | 연결 `ACTIVE` 복구 (순위 제외 표시는 유지) |

### 6-8. 화면 확인 목록
- `rooms.html`(방 목록), `room.html?roomId=<방 id>`(방 상세 — 파라미터 이름은 `roomId`), `dashboard.html`(내 지출), `mypage.html`(통장/내 챌린지)

## 7. 테스트 후 정리

1. 4장 정리 SQL 실행 (더미 방/사용자 삭제)
2. Mock_Pay 테스트 계좌/결제는 필요하면 Mock_Pay DB에서 삭제 (로컬 전용 데이터)
3. 카카오 Client Secret을 공유했다면 **재발급**
