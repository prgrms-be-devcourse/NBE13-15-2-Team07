# NBE13-15-2-Team07

2026년 프로그래머스 2차 프로젝트 07팀

## 파트별 문서

| 파트 | 문서 | 내용 |
|:---|:---|:---|
| 인증 · 회원 · 공통(global) | [docs/README-auth.md](docs/README-auth.md) | 카카오 로그인, 토큰 재발급·로그아웃, 내 정보, 회원 탈퇴, 공통 설정 |
| 결제 연동(payment) | [README_payment.md](README_payment.md) | 통장 연결(L1~L3), 결제 승인·취소 수신(X1·X2), Redis 중복 방지, 서버 간 인증 |
| 방(room) | [README_room.md](README_room.md) | 방 만들기·조회·참여·취소 API, 시작일 스케줄러, Redis 락·캐시 |
| 참여 · 지출 · 결과 · 보상 | [README_ParticipationAndReward.md](README_ParticipationAndReward.md) | 지출 집계, 챌린지 정산, 순위·통계·티어 점수 |
| 티어 | [README_Tier.md](README_Tier.md) | 티어 규칙, 조회 API, 점수 반영 검증, 웹 경로 정리, 시드 |
| 트랜잭션 · 통장 연결 검증 | [README_Transactional.md](README_Transactional.md) | Mock_Pay 통장 확인(M8), `link()` 3단계 트랜잭션, 동시 요청 409, 후속 제안 |

## 연동 테스트 (웹 + Mock_Pay)

- 순서와 설정은 `MOCKPAY_TEST_NOTES.md`를 따릅니다.
- `seed.sql`은 진행 중인 방 `mockpay-test`와 더미 사용자 dummyA, dummyB(통장 연결 포함)를 만듭니다. 정산이 끝난 방 위에서도 다시 실행할 수 있습니다.
- **Mock_Pay와 팀 서버를 함께 올려야 합니다.** 통장 연결은 Mock_Pay의 통장 조회 API(M8)에 의존합니다.
