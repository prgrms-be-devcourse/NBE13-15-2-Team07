# 방 · 참여 (room)

> 방 담당 파트 README
> 방 만들기·조회·참여·취소 API 7개, 시작일 스케줄러, 방 참여 Redis 락, 방 만들기 선택지 캐시

---

## 1. 담당 범위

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

## 2. 파일 구조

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

## 3. 방 규칙

### 기간 · 상한선 (`PeriodType`)

| 기간 | 일수 | 상한선 (원) |
|---|---|---|
| `WEEK1` | 7 | 50,000 / 100,000 / 150,000 / 200,000 |
| `WEEK2` | 14 | 100,000 / 200,000 / 300,000 / 400,000 |
| `WEEK4` | 28 | 400,000 / 600,000 / 800,000 / 1,000,000 |

- 종료일 = 시작일 + 일수 - 1 (서버가 계산)
- 시작일은 **내일 ~ 14일 뒤** (`StartDatePolicy`, `Clock` 기준)
- 정원 2~50명, 제외 카테고리 0~4개 (`excludable = true`인 카테고리만)

### 방 상태

```
RECRUITING ──(시작일 00:00, 2명 이상)──▶ IN_PROGRESS ──(종료)──▶ SETTLING ──▶ SETTLED
    │                                        │                  (결과 파트)
    └──(시작일 2명 미만 / R7로 0명)──▶ DELETED ◀──(P2 포기 후 2명 미만, 참여 파트)
```

- 상태는 setter가 아니라 `Room`의 상태 메서드(`start()`, `delete()`)로만 바꿉니다. 허용되지 않은 전이는 `IllegalStateException`
- `DELETED`는 행을 지우지 않는 **소프트 삭제**입니다.

### 초대 코드
- 비공개 방만 발급, 공개 방은 `null`
- 영문 대문자·숫자 8자리 (`SecureRandom`), `room.invite_code`는 `utf8mb4_bin` + `UNIQUE` + `CHECK '^[A-Z0-9]{8}$'`
- R4에서는 그 방 멤버에게만 보입니다.

---

## 4. API별 검사 순서

명세의 오류 우선순위 **401 → 400 → 404 → 403 → 409**를 따르고, 모든 검사가 저장보다 먼저라 **거절한 요청은 데이터를 바꾸지 않습니다.**

### R2 방 만들기

| 순서 | 검사 | 오류 |
|---|---|---|
| 400 | `@Valid` 형식 → 제목(공백 제거 후 1~30자) → 기간별 상한선 → 시작일 범위 → 제외 카테고리(중복·존재·`excludable`) | `VALIDATION_ERROR` |
| 404 | 회원 | `USER_NOT_FOUND` |
| 409 | 통장 연결 → 이미 참여 중 → 재참여 제한 | `PAYMENT_LINK_REQUIRED` / `ALREADY_PARTICIPATING` / `REJOIN_NOT_ALLOWED_YET` |
| 저장 | 방(`RECRUITING`) + 만든 사람의 참여(`ACTIVE`) | — |

### R6 방 참여

| 순서 | 검사 | 오류 |
|---|---|---|
| 400 | `roomId`·`inviteCode` 중 정확히 하나 / 초대 코드 형식(`[A-Z0-9]{8}`) | `VALIDATION_ERROR` |
| 404 | 방(`roomId`) / 초대 코드로 방 / 회원 | `ROOM_NOT_FOUND` / `INVALID_INVITE_CODE` / `USER_NOT_FOUND` |
| 403 | 비공개 방인데 `roomId`로 참여 | `INVITE_CODE_REQUIRED` |
| 409 | 통장 → 모집 중(상태 `RECRUITING` **그리고** 오늘 < 시작일) → 이미 참여 중 → 재참여 제한 → 정원 | `PAYMENT_LINK_REQUIRED` / `ROOM_NOT_RECRUITING` / `ALREADY_PARTICIPATING` / `REJOIN_NOT_ALLOWED_YET` / `ROOM_FULL` |

- 상태와 날짜를 **둘 다** 보는 이유: 스케줄러가 00:00에 상태를 바꾸기 전이나 실패한 경우에도 시작한 방에 들어가지 않게 하려고

### R7 시작 전 참여 취소

| 순서 | 동작 | 오류 |
|---|---|---|
| 1 | 방 확인 | 404 `ROOM_NOT_FOUND` |
| 2 | 내 `ACTIVE` 참여 확인 | 403 `NOT_ROOM_MEMBER` |
| 3 | 시작 전인지 (상태 + 날짜) | 409 `ROOM_NOT_RECRUITING` |
| 4 | 참여 행 삭제 (**하드 삭제**) | — |
| 5 | `User.restrictRejoin(today)` → 다음 날부터 참여·방 만들기 가능 | — |
| 6 | 남은 `ACTIVE` 참여자가 0명이면 `room.delete()` → `DELETED` | — |

- 6번의 `count`는 JPQL이라 Hibernate가 실행 직전에 **flush**해서 4번의 DELETE가 먼저 반영됩니다.

### R4 · R8
- R4: 비공개 방은 멤버만 조회 (아니면 403 `NOT_ROOM_MEMBER`), 비로그인도 공개 방은 조회 가능
- R8: 로그인 + 멤버만, `@EntityGraph(attributePaths = "user")`로 회원을 함께 조회해 N+1 방지

### 만든 사람 (`creator`, `isCreator`, `creatorNickname`)
- `room` 테이블에 만든 사람 컬럼이 없어서, **그 방에 가장 먼저 참여한 사람**(`participation.id`가 가장 작은 행)을 만든 사람으로 봅니다. R2에서 방과 만든 사람의 참여를 함께 저장하므로 첫 참여자가 만든 사람입니다.
- R4: `findFirstByRoomIdOrderByIdAsc`로 만든 사람을 찾아 `creator { userId, nickname }`, 로그인한 본인이면 `isCreator = true` (비로그인도 만든 사람은 보임)
- R8: 참여자마다 `isCreator` 표시
- R3: 방마다 조회하지 않고, 페이지의 방 id들로 **한 번에** 조회 (`findCreatorParticipations`: 방별 `min(participation.id)` 서브쿼리 + `join fetch user`) → `Map<방 id, 닉네임>`

### 멤버 · 인원 판단 (정산 이후 포함)
| 방 상태 | 멤버 판단 (R4·R8 접근) | 인원 · 목록 (R4 `memberCount`, R8) |
|---|---|---|
| `RECRUITING`, `IN_PROGRESS` | 그 방에 **참여 기록이 있으면** 멤버 (`existsByRoomIdAndUserId`) | `ACTIVE`만 |
| `SETTLING`, `SETTLED` | 같음 | `ACTIVE` + `COMPLETED` + `GIVEN_UP` (끝까지 한 사람 + 포기한 사람) |

- 이유: 정산이 끝나면 참여 상태가 `ACTIVE` → `COMPLETED`로 바뀌어서, `ACTIVE`만 멤버로 보면 **자기가 참여했던 비공개 방을 못 보고 인원도 0명**이 되기 때문입니다.
- R7로 취소한 사람은 참여 행이 지워지므로 멤버가 아닙니다.

---

## 5. 시작일 스케줄러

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

## 6. Redis

### 6.1 방 참여 락 (`RoomLockFacade` → 공통 `RedisLockManager`)

| API | 락 키 (순서대로) | 이유 |
|---|---|---|
| R2 | `lock:user:{userId}` | 같은 사람의 중복 요청 (방은 아직 없음) |
| R6 | `lock:room:{roomId}` → `lock:user:{userId}` | 정원을 다투는 방 + 같은 사람. 팀 전체가 같은 순서로 잡아 교착 방지 |
| R7 | `lock:room:{roomId}` | 같은 방의 참여·취소를 한 번에 하나씩 |

- TTL 3초, 락을 못 잡으면 기다리지 않고 409 `REQUEST_IN_PROGRESS`
- 초대 코드로 참여하면 먼저 코드로 방 id를 찾고 같은 키로 잠급니다. 없는 코드는 락 없이 404
- **Facade에는 `@Transactional`을 두지 않습니다.** 붙이면 서비스가 바깥 트랜잭션에 참여해 커밋이 락 해제보다 늦어지고, 그 틈에 다음 요청이 커밋되지 않은 참여를 보지 못해 정원 검사를 통과할 수 있습니다.
- "한 사람당 진행 중 참여 1개"는 DB가 마지막에 막습니다 (`active_user_id` 생성 컬럼 + `UNIQUE`). 정원은 DB 제약으로 표현할 수 없어서 서비스 검사 + 락으로 지킵니다.

### 6.2 R1 선택지 캐시 (`RoomOptionsCache`)

| 항목 | 값 |
|---|---|
| 캐시 이름 | `CacheNames.ROOM_OPTIONS` → Redis 키 `cache:roomOptions::SimpleKey []` |
| 캐시하는 것 | 기간·상한선, 제외 가능 카테고리 (`RoomStaticOptions`) |
| 캐시하지 않는 것 | 시작일 범위 — 날짜가 바뀌면 달라져서 요청마다 계산 |
| TTL | 1시간 (`spring.cache.redis.time-to-live`) |
| 무효화 | 카테고리 추가·수정·삭제 시 `CategoryService`의 `@CacheEvict(ROOM_OPTIONS)` |

- `@Cacheable`도 프록시로 동작하므로 `RoomService` 안이 아니라 별도 빈에 두었습니다.

---

## 7. 성능 개선: R3 목록 N+1

### 문제
`rooms.map(room -> toSummary(room))`이 방마다 `toSummary`를 호출하고, 그 안에서 **참여자 수 COUNT · 제외 카테고리 지연 로딩(`@ElementCollection`) · 카테고리 이름 조회**가 방마다 실행됐습니다.
→ 요청 1번당 쿼리 **1 + 방 개수 × 3** (기본 페이지 20개면 61번)

### 해결

| 반복되던 조회 | 바꾼 방법 |
|---|---|
| 참여자 수 | 방 id를 모아 `countActiveByRoomIds` (`IN` + `GROUP BY`) 1회 → `Map<방 id, 개수>`, 0명은 `getOrDefault(..., 0L)` |
| 제외 카테고리 | `Room.excludedCategoryIds`에 `@BatchSize(size = 50)` → `IN` 쿼리 1회 (size는 최대 페이지 크기 50에 맞춤) |
| 카테고리 이름 | 모든 방의 카테고리 id를 `Set`으로 모아 `findAllById` 1회 → `Map<카테고리 id, 이름>` |

- 컬렉션 fetch join은 페이징을 DB가 아닌 메모리에서 하게 되므로(HHH90003004) 쓰지 않았습니다.
- 이후 만든 사람 닉네임(`creatorNickname`)도 같은 방식(방 id를 모아 한 번에 조회 → Map)으로 추가해서, 현재는 **요청당 5번**(방 개수와 무관)입니다. 아래 측정값은 만든 사람 조회를 넣기 전(4번) 기준입니다.

### 결과

| 측정 | 개선 전 | 개선 후 |
|---|---|---|
| SQL 로그 (공개 방 5개) | 16번 | **4번** (방 개수와 무관) |
| k6 평균 응답 시간 | 120.28ms | **19.46ms** |
| k6 p95 응답 시간 | 147.48ms | **26.42ms** |
| k6 처리량 | 165.5 req/s | **1,011 req/s** |

- k6 조건: 로컬 PC, 공개 방 50개, R3 첫 페이지(20개), 동시 사용자 20명이 30초 동안 연속 호출, 워밍업 1회 후 측정, SQL 로그 끔
- 로컬 측정이라 절대 수치가 아니라 **같은 조건의 전후 비교**입니다.

---

## 8. 검증

### 8.1 테스트 실행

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

### 8.2 실제 호출 확인 (로컬, 12/1)
- R1·R2·R3·R4·R6·R7·R8 모두 IntelliJ HTTP Client로 호출해 정상·오류 응답 확인
- R1 두 번째 호출부터 카테고리 조회 SQL이 나가지 않고, Redis에 `cache:roomOptions::SimpleKey []` 생성 확인
- R7 마지막 사람 취소 → 방 `DELETED`, 참여 행 삭제, 같은 날 R6·R2 재시도 409 `REJOIN_NOT_ALLOWED_YET` 확인

---

## 9. 협업 내용

| 상대 파트 | 내용 |
|---|---|
| 회원·공통 | `LoginUser`, `RedisLockManager.executeWithLock`, `SliceResponse`, `Clock` 사용. 재참여 제한은 `User.restrictRejoin` / `User.canJoin` |
| 회원 탈퇴 (U6) | 모집 중인 방 참여는 `RoomLockFacade.leave`로 취소 (트랜잭션 밖에서 호출) |
| 결제 연동 | 통장 연결 여부 `PaymentLinkService.isLinked` (R2·R6) |
| 참여·결과 | `ParticipationRepository`를 함께 사용, 인원 부족으로 닫힌 방의 참여자 상태 `ROOM_CANCELED` 협의 |
| 카테고리 | 제외 가능 여부는 `Categories.excludable`을 읽기만 함. 카테고리 변경 시 `ROOM_OPTIONS` 캐시 무효화 |

---

## 10. 명세 v4.1과 다르게 정한 것 · 남은 것

| 항목 | 명세 | 구현 | 이유 · 상태 |
|---|---|---|---|
| 참여 상태 | `JOINED` | `ACTIVE` | 팀 schema·코드 기준 |
| R1 `startDateRange.to` | `null` [결정 필요 1] | 14일 뒤 날짜 | R2 검사와 같은 `StartDatePolicy`를 사용 |
| 만든 사람 (`creatorNickname`, `creator`, `isCreator`) | 응답에 포함 | **가장 먼저 참여한 사람** | `room`에 만든 사람 컬럼이 없어 첫 참여자로 판단. 만든 사람이 R7로 취소하면 행이 지워져 **다음 참여자가 만든 사람으로 표시**됨 (만든 사람에게 특별 권한은 없어 기능 영향은 없음) |
| 멤버 판단 (R4·R8) | 방 참여자 | 상태와 상관없이 **참여 기록이 있으면** 멤버 | 정산 뒤에도 참여자가 결과 방을 보게 하려고. 인원 부족으로 취소된 방(`ROOM_CANCELED`)이나 진행 중 포기한 사람도 비공개 방 상세·초대 코드를 볼 수 있음 |
| 초대 코드 충돌 | — | 생성 후 중복 확인 없음 | 36⁸가지라 확률이 매우 낮고, `UNIQUE` 제약이 마지막에 막음 |
| 시작일 스케줄러 실패 | — | 로그만 남김 | 실패한 방은 다음 실행에 다시 시도되지만 계속 실패하면 `RECRUITING`에 남음 → 실패 기록 테이블 + 재시도 검토 |
