# 티어 파트 (Tier)

[← 프로젝트 README로 돌아가기](README.md)

---

## 1. 파트 소개

회원의 `tier_score`로 티어를 계산하고, 포기·정산에서 점수가 바뀌는지를 웹과 Mock_Pay 연동으로 검증했습니다.

- 티어는 DB에 저장하지 않고 점수에서 매번 구합니다 (`User.getTier()` → `Tier.from(score)`).
- 점수는 `users.tier_score`에 저장합니다.
- 이 문서의 범위: 티어 규칙, 조회 API, 점수 반영 검증, 웹 경로 정리, 연동 테스트용 시드.
- 통장 연결 검증과 트랜잭션은 [README_Transactional.md](README_Transactional.md)를 봅니다.

| 티어 | 시작 점수 |
|:---|:---:|
| BRONZE | 0 |
| SILVER | 30 |
| GOLD | 90 |
| PLATINUM | 150 |

---

## 2. 실행 시 필요한 설정

티어 자체에 필요한 환경 변수는 없습니다. 웹 + Mock_Pay 연동으로 확인할 때만 아래가 필요합니다.

| 항목 | 내용 |
|:---|:---|
| MySQL, Redis | 로컬에서 켜져 있어야 합니다 (`docker start kdt-mysql kdt-redis`) |
| Mock_Pay | 포트 8081. 결제 승인으로 지출을 만들 때 필요 |
| 시드 | `seed.sql`, 순서는 `MOCKPAY_TEST_NOTES.md`를 따름 |

---

## 3. API

### 3.1 티어 조회

`GET /api/users/me/Tier` (로그인 필요, 경로의 `Tier`는 대문자)

| 정상 응답 | 오류 |
|:---|:---|
| 200 `{ "score": 45, "Tier": "SILVER" }` | 401 로그인 필요 |

웹은 헤더와 마이페이지 카드에서 이 API를 부릅니다 (`js/tier.js`).

### 3.2 점수가 바뀌는 경우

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

## 4. 검증

### 4.1 테스트 실행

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

### 4.2 웹에서 실제 확인

| 시나리오 | 결과 |
|:---|:---|
| Mock_Pay 결제 승인 후 정산 | 25점 → 45점, 마이페이지에 `SILVER 45점` 표시 |
| 챌린지 포기 | 45점 → 25점, `BRONZE`로 내려감 |
| 시드 더미 포함 정산 | 세 명 모두 순위 반영 (나 +20, dummyA +13, dummyB +6) |

---

## 5. 작업 상세

### 5.1 구현 현황

✅ 완료 · ⬜ 미완료

| 번호 | 기능 | 상태 |
|:---:|:---|:---:|
| T1 | 점수 → 티어 계산, 조회 API | ✅ |
| T2 | 포기 시 -20 (하한 0) | ✅ |
| T3 | 정산 시 순위별 점수 | ✅ |
| T4 | 점수 반영 통합 테스트 | ✅ |
| T5 | 웹 경로를 백엔드에 맞춤 | ✅ |
| T6 | 시드 더미 통장 연결, 재실행 가능 | ✅ |

### 5.2 점수 반영을 확인할 방법이 없었음

- 문제: 정산이 스케줄러에서만 실행되고 호출 API가 없어서, 포기와 정산으로 점수가 바뀌는지 바로 확인할 수 없었습니다.
- 해결: 서비스를 직접 호출하는 `TierScoreIntegrationTest`(11개)를 추가했습니다.

### 5.3 웹과 백엔드 경로 정리

대시보드가 "대상을 찾을 수 없습니다."를 띄우고 포기 버튼이 동작하지 않았습니다. 웹이 `/api/participations/{pid}/...` 형태로 호출했는데 백엔드에는 그 경로가 없었습니다. 백엔드가 기준이므로 웹(`static/js/pages/`)을 맞췄습니다.

| 기능 | 백엔드 API | 웹 변경 |
|:---|:---|:---|
| 챌린지 포기 | `PUT /api/participations/give-up` | `PATCH .../{pid}/give-up`에서 변경 |
| 대시보드 | `GET /api/participations/dashboard` (id 없음, 로그인 사용자 기준) | `.../{pid}/dashboard`에서 변경 |
| 지출 목록 | `GET /api/expenses?start=&end=&categoryId=&page=&size=` (`start`, `end` 필수) | 날짜를 고르면 그 하루, 아니면 방 전체 기간으로 조회 |
| 결과 | `GET /api/participations/me/results/{participationId}` | 사용액 필드를 `myUsedAmount`에서 `usedAmount`로 변경 |

- 지출 목록은 경로뿐 아니라 응답 모양도 달라서 `start`/`end` 기간 파라미터를 쓰도록 바꿨습니다.
- 변경 파일: `dashboard.js`, `result.js`, `room.js`

### 5.4 시드(`seed.sql`) 보완

- 문제 1: 더미(dummyA, dummyB)에게 통장 연결이 없어서 정산 때 `UNLINKED`로 순위에서 빠졌습니다. 내가 유일한 반영자가 되어 점수 계산을 확인하기 어려웠습니다.
- 문제 2: 정산이 끝난 방은 `challenge_result`가 `participation`을 외래키로 잡고 있어서, 시드를 다시 실행하면 방 삭제에서 실패했습니다. `MOCKPAY_TEST_NOTES.md`의 정리 SQL도 마찬가지였습니다.
- 해결: 더미에게 `payment_link`(`ACTIVE`)를 추가하고, 방을 지우기 전에 `challenge_result`와 `room_result_stats`를 먼저 지웁니다. 정리 구간 SQL도 같이 고쳤습니다.

### 5.5 협업 내용

| 상대 파트 | 내용 |
|:---|:---|
| 모의 결제 서버(Mock_Pay) | 결제 승인 → 지출 기록 → 정산 순위로 이어지는 흐름을 웹에서 확인 |
| 참여·정산 | 점수 규칙은 `ParticipationService`, `ResultService`를 그대로 두고 테스트만 추가 |
| 웹 | 백엔드 API를 기준으로 호출 경로 수정 |

### 5.6 남은 것

- `src/main/resources/README.md`(웹 README)의 "강제 시작/정산 API" 안내는 코드에서 찾지 못했습니다. 확인 후 수정이 필요합니다.
