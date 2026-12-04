# 트랜잭션 · 통장 연결 검증 파트 (Transactional)

[← 프로젝트 README로 돌아가기](README.md)

---

## 1. 파트 소개

통장 연결(`POST /api/payment-links`)에서 **Mock_Pay에 실제로 있는 통장 번호만** 연결되게 하고, 그 과정의 트랜잭션과 동시 요청을 정리했습니다.

- 사용 기술: Spring Boot, Spring Data JPA, `TransactionOperations`, `RestClient`, HikariCP
- 이 문서의 범위: 통장 연결 검증, `PaymentLinkService.link()`의 트랜잭션 설계, 동시 요청 409 처리, 트랜잭션 점검 결과.
- 티어 점수와 웹 경로는 [README_Tier.md](README_Tier.md)를 봅니다.

| 위치 | 내용 |
|:---|:---|
| `payment/client/MockPayAccountClient` | Mock_Pay에 번호 하나를 물어봄 (신규) |
| `payment/service/PaymentLinkService` | 연결·조회·해제, 3단계 `link()` |
| `global/error/ErrorCode` | `FINTECH_ACCOUNT_NOT_FOUND`, `PAYMENT_PROVIDER_UNAVAILABLE` 추가 |
| Mock_Pay `Account/*` | 통장 조회 API M8 추가 (별도 저장소) |

---

## 2. 실행 시 필요한 설정

### 2.1 환경 변수

| 이름 | 설명 | 기본값 |
|:---|:---|:---|
| `MOCK_PAY_BASE_URL` | Mock_Pay 주소 (`application.yaml`의 `payment.mock-pay.base-url`) | `http://127.0.0.1:8081` |

- 연결 요청 타임아웃: 연결 2초, 응답 3초.
- **Mock_Pay를 먼저 켜야 합니다.** 꺼져 있거나 M8이 없는 옛 버전이면 모든 통장 연결이 막힙니다.

### 2.2 배포·실행 시 주의

- **Mock_Pay와 팀 서버를 함께 올려야 합니다.** 팀 서버만 새 코드이고 Mock_Pay가 옛 버전이면 조회가 404로 나와 모든 연결이 막힙니다.
- 통장을 연결하려면 Mock_Pay가 켜져 있어야 합니다 (꺼져 있으면 503).

---

## 3. API

### 3.1 통장 연결 L1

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

### 3.2 Mock_Pay 쪽에 추가된 API (M8)

`GET /mock-pay/accounts/{fintechUseNum}`

| 응답 | 의미 |
|:---|:---|
| 200 | 통장 정보 (`fintechUseNum`, `ownerName`, `bankName`, `balance`, `createdAt`) |
| 404 `ACCOUNT_NOT_FOUND` | 없는 번호 |
| 400 `VALIDATION_ERROR` | 24자리 숫자가 아님 |

`MockPayAccountClient.exists()`는 200이면 `true`, 404면 `false`, 그 외 통신 오류는 503으로 바꿉니다.

---

## 4. 검증

### 4.1 테스트 실행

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

### 4.2 웹에서 실제 확인

- 임의 번호 입력: 404와 안내 메시지가 나오고 연결되지 않음
- Mock_Pay에서 발급한 번호: `ACTIVE`로 연결됨

---

## 5. 작업 상세

### 5.1 구현 현황

✅ 완료 · ⬜ 미완료

| 번호 | 기능 | 상태 |
|:---:|:---|:---:|
| V1 | Mock_Pay 통장 조회 API (M8) | ✅ |
| V2 | 연결 시 존재 확인 (404 / 503) | ✅ |
| V3 | 외부 호출 중 DB 커넥션 미점유 (3단계 `link()`) | ✅ |
| V4 | 동시 요청 시 409 매핑 | ✅ |
| V5 | 트랜잭션 후속 개선 | ⬜ (아직 하지 않음) |

### 5.2 아무 24자리 번호나 연결됐음

- 문제: Mock_Pay에서 만들지 않은 번호도 연결됐습니다. 정산 때 그 사용자의 결제는 들어올 수 없는데도 연결 상태였습니다.
- 해결: Mock_Pay에 M8을 추가하고, 팀 서버가 `MockPayAccountClient`로 번호 하나를 물어봅니다. 없으면 404, 확인 불가면 503으로 거절합니다.

### 5.3 외부 호출 중 DB 커넥션 점유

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

### 5.4 동시 요청 시 서버 오류

- 문제: 두 요청이 동시에 들어오면 둘 다 재검사를 통과하고 DB 유니크 제약(`uk_payment_link_user`, `uk_payment_link_fintech`)에서 걸려 500이 났습니다. 처음에는 "재검사로 틈이 아주 좁다"고 판단했지만 틀렸습니다.
- 해결: `DataIntegrityViolationException`을 잡아 먼저 커밋된 쪽 상태를 다시 조회하고, 같은 의미의 409(`ALREADY_LINKED`, `FINTECH_NUM_IN_USE`)로 응답합니다. 둘 다 아니면 원인이 다르므로 그대로 올립니다.
- 검증: `PaymentLinkRaceTest`가 매번 "하나 성공, 하나 409"를 확인합니다. 매핑을 끄면 10번 모두 500으로 실패하는 것도 확인했습니다.

### 5.5 협업 내용

| 상대 파트 | 내용 |
|:---|:---|
| 모의 결제 서버(Mock_Pay) | M8 `GET /mock-pay/accounts/{번호}` 추가 (`AccountController`, `AccountService`, `AccountServiceTest`, `README.md`). 함께 배포 필요 |
| 방·참여 | 통장 연결 여부 `PaymentLinkService.isLinked` 유지, 해제 시 `markRankingExcludedIfInProgress` 유지 |

### 5.6 변경된 파일

| 저장소 | 파일 |
|:---|:---|
| 팀 서버 | `payment/client/MockPayAccountClient.java`(신규), `payment/service/PaymentLinkService.java`, `global/error/ErrorCode.java`, `application.yaml` |
| 팀 서버 (테스트) | `MockPayAccountClientTest`, `PaymentLinkConnectionTest`, `PaymentLinkRaceTest`(이상 신규), `PaymentLinkServiceTest`, `PaymentLinkControllerTest` |
| 팀 서버 (문서) | `MOCKPAY_TEST_NOTES.md` (404, 503, `MOCK_PAY_BASE_URL` 추가) |
| Mock_Pay | `Account/Controller/AccountController.java`, `Account/Service/AccountService.java`, `AccountServiceTest`(신규), `README.md` |

### 5.7 트랜잭션 점검 결과와 후속 제안 (아직 하지 않음)

코드를 읽고 판단한 내용이라 재현 테스트부터 만드는 것을 권합니다.

| 대상 | 문제 | 제안 |
|:---|:---|:---|
| `User` 엔티티 | 모든 컬럼을 덮어쓰는 UPDATE라, 정산과 닉네임 변경이 겹치면 한쪽 값이 되살아날 수 있음 (`@Version`도 없음) | `@DynamicUpdate` |
| `RoomService.join`, `leave`, `startRoom` | `findById`만 써서 DB 행 잠금 없이 TTL 3초 Redis 락에만 의존. DB가 느리면 정원을 넘길 수 있음 | `findByIdForUpdate` (`giveUp`, `settleRoom`은 이미 사용) |
| `ResultService.closeRoom` | 한 트랜잭션에 잠금도 방별 격리도 없음 | 방마다 트랜잭션과 잠금, 실패 격리 (`settleRoom`과 같은 방식) |
| 결제 수신 X1 | Redis `PROCESSING` 표시 후 서버가 죽는 틈 | 알려진 trade-off로 유지 |
