# 인증 · 회원 · 공통(global) 파트

---

## 1. 파트 소개
- 카카오 로그인, JWT 인증, 회원 정보·탈퇴를 담당합니다.
- 모든 도메인이 함께 쓰는 `global` 공통 코드(보안 설정, 오류 처리, Redis 락, 페이지 응답, Clock, CORS, 닉네임 검증)를 작성했습니다.

### 기술 스택
- Java 21
- Spring Boot 4.2.0 (Spring Web MVC, Spring Data JPA, Validation, Spring Data Redis, RestClient)
- Spring Security, OAuth2 Client (카카오 로그인)
- jjwt 0.13.0 (JWT 발급·검증, HS256)
- MySQL (Docker `kdt-mysql`, 포트 `3307`, DB `kdt_project2`)
- Redis (Docker `kdt-redis`, refresh 토큰 저장·락)
- Gradle, Lombok

### 담당 API

| ID | 메서드 · 경로 | 설명 | 권한 | 성공 |
|---|---|---|---|---|
| A1 | `GET /oauth2/authorization/kakao` | 카카오 로그인 시작 (가입 포함) | 공개 | 302 → 프론트 |
| A2 | `POST /api/auth/refresh` | access 토큰 재발급 (refresh 쿠키 사용) | 공개 | 200 |
| A3 | `POST /api/auth/logout` | 로그아웃 (refresh 폐기) | USER | 204 |
| A4 | `POST /api/dev/login` | 개발용 로그인 (`local` 프로필에서만 존재) | 공개 | 200 |
| U1 | `GET /api/users/me` | 내 정보 조회 | USER | 200 |
| U2 | `PATCH /api/users/me` | 닉네임 수정 | USER | 200 |
| U3 | `GET /api/users/me/participations` | 내 참여 목록 (Page) | USER | 200 |
| U6 | `DELETE /api/users/me` | 회원 탈퇴 | USER | 204 |

### 패키지 구조 요약

```
com.kdt.nbe13152team07
├── user
│   ├── entity        User, Role
│   ├── repository    UserRepository
│   ├── service       AuthService (발급·재발급·로그아웃), UserService (U1·U2·U3·U6)
│   ├── controller    AuthController (A2·A3), UserController (U1·U2·U3·U6)
│   └── dto           TokenResponse, IssuedTokens, DevLoginRequest, MyProfileResponse,
│                     NicknameUpdateRequest, ParticipationFilter, ParticipationSummaryResponse
└── global
    ├── security      SecurityConfig, JwtProvider, JwtAuthenticationFilter, JwtEntryPoint,
    │                 JwtAccessDeniedHandler, LoginUser, RefreshTokenStore, RefreshTokenCookie
    │   └── oauth     CustomOAuth2UserService, KakaoUserInfo, KakaoOAuth2User,
    │                 OAuth2SuccessHandler, OAuth2FailureHandler, KakaoUnlinkClient
    ├── config        ClockConfig, CacheConfig, CacheNames, CorsConfig
    ├── error         ErrorCode, BusinessException, ErrorResponse, GlobalExceptionHandler
    ├── redis         RedisLockManager
    ├── common        PageResponse, SliceResponse
    ├── validation    @Nickname, NicknameValidator
    └── dev           DevAuthController (A4, local 전용)
```

---

## 2. 실행 방법

- 사전 준비 : JDK 21, Docker, Git

### 2.1 환경 변수

`application.yaml`이 `spring.config.import`로 프로젝트 루트의 `.env`를 불러옵니다.<br>
`.env`는 저장소에 포함되지 않으므로 예시 파일을 복사해 값을 채웁니다.

```powershell
Copy-Item .env.example .env       # macOS·Linux: cp .env.example .env
```

| 키 | 설명 | 예시 값 |
|---|---|---|
| `DB_USERNAME`, `DB_PASSWORD` | MySQL 계정 | `root` / `your_password` |
| `REDIS_HOST`, `REDIS_PORT` | Redis 주소 (선택, 기본 `127.0.0.1:6379`) | `127.0.0.1` / `6379` |
| `JWT_SECRET` | UTF-8 32바이트 이상 (짧으면 앱 시작 실패) | 64자 16진수 문자열 |
| `KAKAO_CLIENT_ID`, `KAKAO_CLIENT_SECRET` | 카카오 REST API 키, Client Secret. 비어 있으면 앱 시작 실패 | 키가 없으면 `dummy` |
| `KAKAO_ADMIN_KEY` | 탈퇴 시 연결 끊기용. 실제 값은 1번 담당만 사용 | `dummy` |
| `FRONTEND_ORIGIN` | CORS 허용 출처, 로그인 후 이동 주소 (기본 `http://localhost:3000`) | `http://localhost:3000` |
| `PAYMENT_API_KEY` | 결제 서버 API 키 (결제 파트, 비어 있으면 앱 시작 실패) | 팀에서 공유받은 값 |

### 2.2 DB · Redis 준비

```bash
docker run -d --name kdt-mysql -p 3307:3306 -e MYSQL_ROOT_PASSWORD=your_password -e MYSQL_DATABASE=kdt_project2 mysql:8.4
docker run -d --name kdt-redis -p 127.0.0.1:6379:6379 redis:7
```

- 이미 컨테이너가 있으면 `docker start kdt-mysql kdt-redis`로 실행만 합니다.
- 테이블은 `src/main/resources/schema.sql`로 만듭니다. (`ddl-auto: none`)
- `schema.sql`은 테이블을 DROP 후 다시 만드므로, 기존 데이터가 있으면 바뀐 컬럼만 직접 추가하는 편이 안전합니다.
- A4 개발용 로그인을 쓰려면 활성 회원이 DB에 있어야 합니다. 예:

```sql
INSERT INTO users (id, kakao_id, nickname, role) VALUES (1, 'dev-user-1', 'devuser', 'USER');
INSERT INTO users (id, kakao_id, nickname, role) VALUES (2, 'dev-admin-1', 'devadmin', 'ADMIN');
```

### 2.3 백엔드 실행

```bash
./gradlew bootRun             # Windows: .\gradlew bootRun
```

- `application.yaml`에서 `local` 프로필이 켜져 있어 A4 개발용 로그인이 등록됩니다.
- 로그에 `Started Nbe13152Team07Application`이 나오면 `8080` 포트로 실행된 것입니다.

### 2.4 로그인 방법

**카카오 없이 로그인하기 (A4, `local` 프로필)**

```
POST /api/dev/login
Content-Type: application/json

{ "userId": 1 }
```
- 응답 본문의 `accessToken`을 `Authorization: Bearer ...`로 사용합니다.
- refresh 쿠키도 함께 발급되어 A2·A3 테스트가 가능합니다.
- 탈퇴했거나 없는 회원이면 404 `USER_NOT_FOUND`

**실제 카카오 로그인**
- 브라우저에서 `http://localhost:8080/oauth2/authorization/kakao`
- 카카오 콘솔 Redirect URI에 `http://{접속한 호스트}:8080/login/oauth2/code/kakao`가 등록되어 있어야 합니다. 없으면 KOE006 오류가 납니다.
- **`localhost`와 `127.0.0.1`을 섞어 쓰지 마세요.** 브라우저가 다른 사이트로 봐서 refresh 쿠키가 실리지 않습니다.

**프론트 연동**
- A2·A3·U6 요청에는 `credentials: 'include'` (axios는 `withCredentials: true`)
- 그 외 요청은 `Authorization: Bearer {accessToken}`만

---

## 3. 검증

### 3.1 API 확인 요청 (`requests/auth-check.http`)

IntelliJ HTTP Client로 실행합니다. 2.3의 백엔드가 실행 중이고, DB에 활성 회원 2명(기본 id `1`, `2`)이 있어야 합니다.<br>
파일을 열고 상단 **Run All**을 누르거나, 위에서 아래로 각 요청 옆 ▶ 버튼을 순서대로 누릅니다.

- 각 요청 아래 `> {% %}` 블록이 기대 결과를 자동으로 확인하고, 결과는 **Services** 창에 통과/실패로 표시됩니다.
- 발급받은 access 토큰은 `client.global`에 저장되어 다음 요청에 자동으로 쓰입니다.
- refresh 쿠키는 HTTP Client가 저장했다가 `/api/auth` 요청에 자동으로 실어 보냅니다.
- U2에서 바꾼 닉네임은 마지막 **정리-1** 요청에서 원래대로 되돌리므로 여러 번 실행해도 됩니다.

**변수**

| 변수 | 값 | 사용처 |
|:---|:---|:---|
| `baseUrl` | `http://127.0.0.1:8080` | 모든 요청 |
| `userId` | `1` | A4 이후 정상 요청 (테스트할 회원) |
| `otherUserId` | `2` | 준비-1·2 (E6 닉네임 중복용 다른 회원) |
| `missingUserId` | `999999` | E3 (없는 회원) |

**정상 요청**

| 순서 | 대상 API | 상황 | 기대 결과 |
|:---:|:---|:---|:---|
| 준비-1·2 | A4, U1 | 다른 회원으로 로그인해 닉네임 저장 | 200 |
| A4 | A4 | 개발용 로그인 | 200, `accessToken`, `expiresIn: 1800`, `refresh_token` 쿠키 |
| U1 | U1 | 내 정보 조회 | 200, `userId`·`nickname`·`paymentLinked` |
| U2 | U2 | 닉네임 `"  확인용닉네임  "` 으로 수정 | 200, 앞뒤 공백 제거된 `nickname` |
| U3-1 | U3 | `status=ONGOING` | 200, `content`, `page: 0`, `size: 20` |
| U3-2 | U3 | `status=FINISHED&page=0&size=5` | 200, `size: 5` |
| U3-3 | U3 | `size=100` | 200, `size: 50` (최대값 제한) |
| A2 | A2 | refresh 쿠키로 재발급 | 200, 새 `accessToken` + 새 `refresh_token` 쿠키 |
| U1-2 | U1 | 재발급받은 access로 조회 | 200 |

**오류 요청**

| 번호 | 대상 API | 상황 | 기대 결과 |
|:---:|:---|:---|:---|
| E1 | U1 | 토큰 없음 | 401 `UNAUTHORIZED` |
| E2 | U1 | 위조 토큰 | 401 `UNAUTHORIZED` |
| E3 | A4 | 없는 회원 | 404 `USER_NOT_FOUND` |
| E4 | A4 | `userId` 누락 | 400 `VALIDATION_ERROR`, `fieldErrors.userId` |
| E5 | U2 | 닉네임 1자 | 400 `VALIDATION_ERROR`, `fieldErrors.nickname` |
| E6 | U2 | 다른 회원이 쓰는 닉네임 | 409 `NICKNAME_DUPLICATED` |
| E7 | U3 | `status=WRONG` | 400 `VALIDATION_ERROR`, `fieldErrors.status` |

**정리**

| 순서 | 대상 API | 상황 | 기대 결과 |
|:---:|:---|:---|:---|
| 정리-1 | U2 | 원래 닉네임으로 복구 | 200 |
| A3 | A3 | 로그아웃 | 204, `refresh_token` 쿠키 삭제 (`Max-Age=0`) |
| E8 | A2 | 로그아웃 후 재발급 | 401 `UNAUTHORIZED` |

### 3.2 회원 탈퇴 확인 (`requests/auth-withdraw.http`)

U6은 되돌릴 수 없어 파일을 따로 두었습니다. 탈퇴시킬 테스트 회원을 먼저 넣고 실행합니다.

```sql
INSERT INTO users (id, kakao_id, nickname, role) VALUES (9001, 'withdraw-test-9001', '탈퇴테스트', 'USER');
```

| 순서 | 대상 API | 상황 | 기대 결과 |
|:---:|:---|:---|:---|
| U6-1 | A4 | 테스트 회원으로 로그인 | 200 |
| U6 | U6 | 회원 탈퇴 | 204, `refresh_token` 쿠키 삭제 |
| U6-2 | U1 | 탈퇴 직후 남은 access로 조회 | 401 `USER_WITHDRAWN` |
| U6-3 | A4 | 탈퇴한 회원으로 로그인 | 404 `USER_NOT_FOUND` |

- 실행 후 이 회원은 `deleted_at` 기록, `kakao_id` NULL 상태로 남습니다. 다시 확인하려면 id·kakao_id·nickname을 바꿔 새 회원을 넣고 `@withdrawUserId`도 같이 바꿉니다.
- `KAKAO_ADMIN_KEY`가 `dummy`면 서버 로그에 `카카오 연결 끊기 실패` 경고가 남지만, 탈퇴는 정상 처리됩니다. (의도된 동작)

### 3.3 확인 결과

2026-12-04 로컬 환경에서 IntelliJ HTTP Client로 `auth-check.http`·`auth-withdraw.http`를 각각 **Run All**로 실행해 **모든 검사를 통과**했습니다.

---

## 4. 동작 설명

### 4.1 인증 흐름

```
[브라우저]                 [백엔드]                              [카카오]
    │  A1 /oauth2/authorization/kakao ──▶                              │
    │ ◀──────────── 302 카카오 로그인 페이지 ───────────────────────────│
    │  로그인 ───────────────────────────────────────────────────────▶ │
    │  /login/oauth2/code/kakao ──▶ CustomOAuth2UserService            │
    │                              (kakao_id로 회원 찾기, 없으면 가입)  │
    │                             OAuth2SuccessHandler                 │
    │                              (refresh 쿠키 발급, Redis 저장)      │
    │ ◀── 302 {FRONTEND_ORIGIN}/oauth/callback + Set-Cookie            │
    │  A2 POST /api/auth/refresh (쿠키) ──▶ { accessToken, expiresIn } │
    │  이후 API : Authorization: Bearer {accessToken}                  │
```

- access 토큰은 **URL에 싣지 않습니다.** 프론트가 콜백 페이지에서 A2를 호출해 본문으로 받습니다.
- 로그인 실패 시 `{FRONTEND_ORIGIN}/login?error`로 이동합니다. 원인은 서버 로그에만 남깁니다.

**토큰 · 쿠키 · Redis**

| 항목 | 값 |
|---|---|
| access | 30분, 클레임 `sub`(userId) · `role` · `tokenType=access`, HS256 |
| refresh | 14일, 클레임 `sub` · `tokenType=refresh` |
| refresh 쿠키 | `refresh_token`, HttpOnly, `Path=/api/auth`, SameSite=Lax, Secure는 yaml 설정 |
| Redis | `refresh:{userId}` = refresh의 SHA-256 해시, TTL 14일, 회원당 1개 |
| 재발급 | 매번 access·refresh 둘 다 새로 발급 (이전 refresh는 무효) |

**401 응답 구분 (프론트 처리)**

| code | 의미 | 프론트 처리 |
|---|---|---|
| `TOKEN_EXPIRED` | access 만료 | A2로 재발급 후 원래 요청 재시도 |
| `UNAUTHORIZED` | 토큰 없음·위조·refresh 실패 | 로그인 화면으로 |
| `USER_WITHDRAWN` | 탈퇴 직후 남은 access로 요청 | 토큰 삭제 후 로그인 화면으로 |

### 4.2 회원 규칙

**닉네임**
- 앞뒤 공백 제거 후 **2~10자** (이모지도 1자로 셈, `@Nickname`)
- **중복 불가** (`uk_users_nickname`, 대소문자 구분 없음) → 409 `NICKNAME_DUPLICATED`
- 탈퇴 회원의 닉네임도 계속 점유
- 가입 시 카카오 닉네임 처리
  - 공백 제거 후 10자로 자름
  - 2자 미만이거나 없으면 `짠돌이`
  - 중복이면 앞 6자 + 숫자 4자리, 최대 5번 시도 → 모두 실패하면 로그인 실패 페이지로

**회원 탈퇴 (U6, soft delete)**

순서대로 진행되며, 회원·참여·지출·통장 기록은 **삭제하지 않습니다.**

1. 참여 정리: 모집 중인 방 → 참여 취소, 진행 중인 방 → 포기
2. 통장 연결 해제 (재가입 후 같은 통장을 다시 연결할 수 있게)
3. `users.deleted_at` 기록 + `kakao_id` NULL (`ck_users_withdrawal` 제약상 둘을 함께 변경)
4. Redis refresh 삭제 + refresh 쿠키 삭제
5. 카카오 연결 끊기 (Admin 키, 3초 타임아웃, 실패해도 탈퇴는 유지하고 로그만)

- 같은 카카오 계정으로 다시 로그인하면 **새 회원**으로 가입됩니다.
- 탈퇴 직후 남은 access(최대 30분)로 U1~U3·U6을 호출하면 401 `USER_WITHDRAWN`

**재참여 제한 (`users.rejoinable_from`)**
- 참여 취소·포기한 다음 날 00:00부터 다시 참여 가능
- 방·참여 담당 코드에서 `User.restrictRejoin(today)`로 기록하고 `User.canJoin(today)`로 확인

**U3 내 참여 목록**
- `?status=ONGOING` → 참여 상태 `ACTIVE`
- `?status=FINISHED` → `GIVEN_UP`, `COMPLETED` (`ROOM_CANCELED`는 제외)
- `page`, `size` 사용 (기본 0/20, 최대 50). 정렬은 최근 참여순 고정 (`sort` 파라미터 무시)
- `ranked`: 정산 결과 없음 → `null`, 순위 있음 → `true`, 순위 제외 → `false`

---

## 5. 구현 현황

✅ 완료 · ⬜ 미완료

| ID | 기능 | 상태 |
|:---:|:---|:---:|
| A1 | 카카오 로그인 (가입 포함) | ✅ |
| A2 | access 토큰 재발급 | ✅ |
| A3 | 로그아웃 | ✅ |
| A4 | 개발용 로그인 | ✅ |
| U1 | 내 정보 조회 | ✅ |
| U2 | 닉네임 수정 | ✅ |
| U3 | 내 참여 목록 | ✅ |
| U6 | 회원 탈퇴 | ✅ |

### 미해결 오류

없음

---

## 6. 팀원용 공통 코드 사용법

### 로그인 사용자 받기
```java
@GetMapping
public ResponseEntity<?> example(@AuthenticationPrincipal LoginUser loginUser) {
    Long userId = loginUser.userId();   // role은 loginUser.role()
}
```
- 인증 필요 경로에서는 필터가 먼저 401을 내므로 `loginUser`는 null이 아닙니다.

### 오류 던지기
```java
throw new BusinessException(ErrorCode.ROOM_FULL);
```
- 응답 형식: `{ "code": "ROOM_FULL", "message": "정원이 찼습니다.", "fieldErrors": {} }`
- `@Valid` 실패 → 400 `VALIDATION_ERROR` + `fieldErrors { 필드: 메시지 }`. 검증 어노테이션에는 `message`를 꼭 적어 주세요.
- 명세에 없는 코드는 `ErrorCode`에 `[명세 외]` 주석을 달아 추가합니다.

### Redis 락 (`lock:room:{id}`, `lock:user:{id}`, TTL 3초)
```java
redisLockManager.executeWithLock(
        List.of(RedisLockManager.roomKey(roomId), RedisLockManager.userKey(userId)),
        () -> service.join(...)     // 안쪽 메서드에 @Transactional
);
```
- 락을 못 잡으면 바로 409 `REQUEST_IN_PROGRESS`
- **`@Transactional` 메서드 바깥에서 호출**해야 합니다. 커밋이 끝난 뒤에 락이 풀려야 합니다.

### 시각
- `LocalDate.now()` 대신 **`Clock`을 주입**해서 `LocalDate.now(clock)`을 씁니다. (Asia/Seoul, 테스트에서 고정 가능)
- `@Scheduled`에는 `zone = "Asia/Seoul"`을 적어 주세요.

### 목록 응답
- `PageResponse.from(page)` → `{ content, page, size, totalElements, totalPages }`
- `SliceResponse.from(slice)` → `{ content, page, size, hasNext }`

### 권한 경로 (SecurityConfig)
| 경로 | 규칙 |
|---|---|
| `POST /api/auth/refresh`, `POST /api/dev/login` | 공개 |
| `GET /api/rooms/options`, `/api/rooms`, `/api/rooms/*`, `/api/categories` | 공개 |
| `/api/external/**` | X-API-KEY (결제 서버) |
| `/api/admin/**` | ADMIN |
| 그 외 | 로그인 필요 |

공개 경로를 추가해야 하면 1번 담당에게 말해 주세요.

### CORS
- `/api/**` 전체 적용. 허용 메서드 GET·POST·PUT·PATCH·DELETE, 헤더 `Authorization`·`Content-Type`, 쿠키 허용
- 다른 메서드나 커스텀 헤더가 필요하면 `CorsConfig`에 추가해야 프론트에서 호출됩니다.
- `@CrossOrigin`, `WebMvcConfigurer.addCorsMappings`는 쓰지 않습니다.

---

## 7. 명세 v4.1과 다르게 정한 것

| 항목 | 명세 | 구현 | 이유 |
|---|---|---|---|
| 탈퇴 표시 | `status=WITHDRAWN`, `withdrawnAt` | `deleted_at` + `kakao_id` NULL | 팀 schema 기준으로 통일 |
| 탈퇴 후 재로그인 | 401 거부 | 새 회원으로 가입 | kakao_id를 비워 재가입 허용 |
| A2 실패 코드 | - | 모두 `UNAUTHORIZED` | 재발급 실패는 전부 재로그인 |
| 닉네임 중복 | [제안] | 확정 (409 `NICKNAME_DUPLICATED`) | 팀 결정 |
| 오류 코드 | 26개 | + 명세 외 (`FORBIDDEN`, `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `INTERNAL_SERVER_ERROR`, `CATEGORY_NOT_FOUND` 등) | 필터·프레임워크 오류도 같은 형식으로 |
| JPA Auditing | - | 사용 안 함 | 시각은 서비스가 `Clock`으로 계산해 전달 |
