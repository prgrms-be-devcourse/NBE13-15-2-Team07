# 지출 절약 챌린지 프론트엔드 (정적 HTML + JS)

빌드 도구 없이 Spring Boot 서버(8080)가 그대로 서빙하는 화면입니다.
같은 주소에서 동작하므로 CORS 설정이 필요 없고, 리프레시 토큰 쿠키도 그대로 오갑니다.

## 1. 넣는 위치

`static` 폴더 안의 내용을 그대로 `src/main/resources/static/`에 복사합니다.

```
src/main/resources/static/
├─ index.html          랜딩
├─ login.html          로그인 (카카오 A1, 개발용 A4)
├─ auth-callback.html  카카오 로그인 성공 후 도착 → A2로 토큰 받기
├─ link.html           통장 연결 (L1, L2)
├─ rooms.html          챌린지 찾기 + 방 만들기 팝업 (R1, R2, R3, R6)
├─ room.html           방 상세: 미리보기 / 참여 중 / 비공개 (R4, R6, R7, R8, S1 팝업)
├─ dashboard.html      지출 내역 (P1, E2, E6, P2)
├─ result.html         결과·랭킹 (S1, S2)
├─ mypage.html         마이페이지 (U1, U2, U3, U6, L2, L3)
├─ css/app.css
├─ js/api.js           fetch 래퍼, 토큰 재발급
├─ js/ui.js            헤더(티어 표시 포함), 토스트, 확인 창, 날짜·금액 포맷
├─ js/tier.js          티어 조회 (GET /api/users/me/Tier), 진행률 계산
├─ js/pages/*.js       화면별 로직
└─ images/mascot.png
```

`http://localhost:8080/` 으로 열면 됩니다.

## 2. 백엔드에서 맞춰야 할 것

### SecurityConfig: 정적 파일 허용

```java
http.authorizeHttpRequests(auth -> auth
    .requestMatchers("/", "/*.html", "/css/**", "/js/**", "/images/**").permitAll()
    .requestMatchers("/oauth2/**", "/login/oauth2/**").permitAll()
    .requestMatchers("/api/auth/refresh", "/api/dev/login").permitAll()
    .requestMatchers(HttpMethod.GET, "/api/rooms/options", "/api/rooms", "/api/rooms/*", "/api/categories").permitAll()
    .requestMatchers("/api/external/**").permitAll()   // X-API-KEY 필터가 따로 검사
    .requestMatchers("/api/admin/**").hasRole("ADMIN")
    .anyRequest().authenticated());
```

- JWT 필터가 토큰이 없는 요청을 바로 401로 끊으면 공개 API(R1·R3·R4·E6)가 막힙니다. 토큰이 없으면 그냥 다음 필터로 넘기고, 인가는 위 설정에 맡겨 주세요.
- 인증 실패 응답은 기획서 오류 형식(`{ code, message, fieldErrors }`)의 JSON이어야 합니다. 프론트는 `code`로 분기합니다.

### 카카오 로그인 성공·실패 핸들러

- 성공: 리프레시 토큰을 쿠키(HttpOnly, `Path=/api/auth`)에 담고 **`/auth-callback.html`로 리다이렉트**합니다. 액세스 토큰은 URL에 싣지 않습니다.
- 실패: `/login.html?error=failed`, 탈퇴 회원이면 `/login.html?error=withdrawn`으로 보냅니다.

### 응답 필드

화면은 API 명세서 v4.1의 필드 이름을 그대로 씁니다. 이름이 바뀌면 `js/pages/` 안에서 해당 필드만 고치면 됩니다. 특히 아래는 화면이 직접 의존합니다.

| 화면 | 필드 |
| --- | --- |
| 방 상세 | R4 `isMember`, `isCreator`, `visibility`, `inviteCode`, `status`, `creator`, `excludedCategories[].name` |
| 방 상세 | R8 `userId`, `nickname`, `isCreator` |
| 지출 내역으로 이동 | U1 `currentParticipation.participationId`, `roomId` (R4에는 participationId가 없어서 U1·U3에서 찾음) |
| 지출 내역 | P1 `dailyRecommended`(시작 전·종료 후 null), E2 `totalUsed`, `totalExcluded`, `hasNext` |
| 결과 | S1 `ranked`, `rank`, `rankedCount`, `excludedReason`, `group.*`(반영자 0명이면 null) |

### 티어

- 헤더(챌린지 찾기·방 상세·지출 내역·결과·마이페이지)와 마이페이지 카드가 `GET /api/users/me/Tier`를 부릅니다. 경로를 소문자로 바꾸면 `js/tier.js`의 `TIER_PATH`만 고치면 됩니다.
- 응답 키는 `Tier`(대문자)와 `tier`(소문자) 둘 다 읽습니다. 소문자로 바꾸는 것을 추천합니다.
- 티어 판단은 백엔드 값을 그대로 씁니다. 진행 바용 다음 기준점은 응답에 `nextTier`, `nextTierScore`가 있으면 그 값을, 없으면 Tier enum과 같은 값(0·30·90·150)을 씁니다. 두 필드를 백엔드에 추가하면 기준점을 enum 한 곳에서만 관리할 수 있습니다.
- 헤더는 화면을 열 때마다 다시 조회하므로, 정산으로 점수가 올라 티어가 바뀌면 다음 화면부터 바로 반영됩니다.

## 3. 동작 방식 요약

- **토큰**: 액세스 토큰은 `sessionStorage`에 둡니다. API가 401을 주면 A2로 한 번 재발급하고 다시 요청합니다. 재발급도 실패하면 로그인 화면으로 보내고, 돌아올 주소를 `next`로 넘깁니다.
- **로그인 직후**: 통장이 없으면(L2 404) 통장 연결 화면, 있으면 원래 가려던 화면이나 챌린지 찾기로 갑니다.
- **방 상세 한 화면이 세 가지 상태를 처리**합니다.
  - 참여 안 함 + 공개 방 → 미리보기, "참여하기"(R6 `{ roomId }`), 참여자 목록은 숨김
  - 참여 안 함 + 비공개 방 → R4가 403이므로 "초대 코드로 참여" 안내
  - 참여 중 → 참여자 목록(R8), 비공개면 초대 코드, 모집 중이면 참여 취소, `SETTLED`면 결과 보기 팝업
- **결과 보기 버튼**은 방 상태가 `SETTLED`일 때만 나타납니다.
- **기간 필터**를 고르면 상한선 선택지가 R1 값으로 바뀌고, R3를 `periodType`, `budgetLimit`으로 다시 조회합니다.

## 4. 테스트 순서 추천

1. `local` 프로필로 서버 실행 → `login.html`의 "개발용 로그인"에서 유저 ID로 토큰 받기 (A4)
2. 모의 결제 서버에서 통장 생성(M1) → `link.html`에서 연결
3. 방 만들기 → 다른 유저 ID로 개발용 로그인해서 참여
4. 강제 시작 API로 진행 중으로 바꾸고, 모의 결제 서버에서 결제 승인 → 지출 내역 확인
5. 강제 정산 API → 결과 팝업과 결과 화면 확인

카카오 로그인은 1~5가 다 붙은 뒤에 연결해도 됩니다.
