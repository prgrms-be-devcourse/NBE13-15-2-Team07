-- =========================================================
-- Mock_Pay 연동 테스트용 시드 데이터 (로컬 개발 DB 전용, kdt_project2)
-- 실행: docker exec -i kdt-mysql mysql -uroot -p<비번> kdt_project2 < seed.sql
--
-- 하는 일
--   1) 진행 중인 방 'mockpay-test'를 만든다 (오늘 기준 2일 전 시작 ~ 4일 뒤 종료, 7일)
--      -> 승인 결제는 "미래 시각 거부" + "진행 중 챌린지에만 기록" 규칙 때문에 이미 시작된 방이 필요하다
--   2) 더미 사용자 dummyA, dummyB와 그들의 지출을 만든다 (순위/통계 화면 확인용)
--      + 더미에게 결제 통장 연결(payment_link, ACTIVE)도 만든다
--      -> 연결이 없으면 정산 때 UNLINKED로 순위에서 빠져 점수(티어)를 못 받는다
--      (이 번호들은 Mock_Pay에 없는 가짜 번호다. DB에 직접 넣으므로 통장 연결 검증과 무관하다)
--   3) 아래 @my_user_id를 채우면, 그 사용자를 이 방에 참여시킨다 (카카오 로그인한 내 계정)
--
-- 다시 실행해도 안전하다 (먼저 이전 시드를 지우고 새로 만든다)
--   정산이 끝난 방(SETTLED)이어도 된다: challenge_result, room_result_stats를 먼저 지운다
-- 지울 때는 맨 아래 "정리" 구간만 실행
-- =========================================================

-- ★ 내 users.id 를 넣는다. (카카오 로그인 후: SELECT id, nickname FROM users ORDER BY id DESC LIMIT 5;)
--   비워 두면(NULL) 방과 더미만 만든다.
SET @my_user_id = NULL;

START TRANSACTION;

-- ---- 이전 시드 정리 (방을 지우면 participation, expense가 CASCADE로 같이 지워짐) ----
-- 정산된 방은 challenge_result가 participation을 외래키로 잡고 있어서 먼저 지워야 방을 지울 수 있다
DELETE FROM challenge_result   WHERE room_id IN (SELECT id FROM room WHERE title = 'mockpay-test');
DELETE FROM room_result_stats  WHERE room_id IN (SELECT id FROM room WHERE title = 'mockpay-test');
DELETE FROM room  WHERE title = 'mockpay-test';
DELETE FROM users WHERE kakao_id IN ('dummy_9001', 'dummy_9002');   -- payment_link도 CASCADE로 같이 지워짐

-- ---- 더미 사용자 ----
INSERT INTO users (kakao_id, nickname, role, tier_score)
VALUES ('dummy_9001', 'dummyA', 'USER', 0),
       ('dummy_9002', 'dummyB', 'USER', 0);

-- ---- 더미 결제 통장 연결 (정산에서 UNLINKED로 제외되지 않도록) ----
INSERT INTO payment_link (user_id, fintech_use_num, status, linked_at)
SELECT id,
       IF(kakao_id = 'dummy_9001', '900000000000000000009001', '900000000000000000009002'),
       'ACTIVE',
       NOW()
FROM users
WHERE kakao_id IN ('dummy_9001', 'dummy_9002');

-- ---- 진행 중인 방 (날짜는 오늘 기준으로 자동 계산) ----
INSERT INTO room (title, period_type, budget_limit, start_date, end_date,
                  visibility, invite_code, max_members, status)
VALUES ('mockpay-test', 'WEEK1', 100000,
        DATE_SUB(CURDATE(), INTERVAL 2 DAY),
        DATE_ADD(CURDATE(), INTERVAL 4 DAY),
        'PUBLIC', 'MPTEST01', 10, 'IN_PROGRESS');
SET @room_id = LAST_INSERT_ID();

-- ---- 참여 (더미 2명 + 내 계정) ----
INSERT INTO participation (user_id, room_id, status)
SELECT id, @room_id, 'ACTIVE'
FROM users
WHERE kakao_id IN ('dummy_9001', 'dummy_9002')
   OR id = @my_user_id;

-- ---- 더미 지출 (category 1=FOOD, 2=CAFE) ----
INSERT INTO expense (participation_id, category_id, amount, merchant_name, spent_at, payment_tx_id)
SELECT p.id, 1, 12000, 'dummy lunch',
       TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 1 DAY), '12:30:00'),
       CONCAT('dummy_tx_', p.id, '_1')
FROM participation p
         JOIN users u ON u.id = p.user_id
WHERE p.room_id = @room_id
  AND u.kakao_id IN ('dummy_9001', 'dummy_9002');

INSERT INTO expense (participation_id, category_id, amount, merchant_name, spent_at, payment_tx_id)
SELECT p.id, 2, 30000, 'dummy cafe',
       TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 1 DAY), '09:10:00'),
       CONCAT('dummy_tx_', p.id, '_2')
FROM participation p
         JOIN users u ON u.id = p.user_id
WHERE p.room_id = @room_id
  AND u.kakao_id = 'dummy_9002';

COMMIT;

-- 확인
SELECT r.id AS room_id, r.title, r.status, r.start_date, r.end_date, u.id AS user_id, u.nickname
FROM room r
         JOIN participation p ON p.room_id = r.id
         JOIN users u ON u.id = p.user_id
WHERE r.title = 'mockpay-test';

-- =========================================================
-- 정리 (테스트 끝난 뒤 이 구간만 실행)
--   DELETE FROM challenge_result  WHERE room_id IN (SELECT id FROM room WHERE title = 'mockpay-test');
--   DELETE FROM room_result_stats WHERE room_id IN (SELECT id FROM room WHERE title = 'mockpay-test');
--   DELETE FROM room  WHERE title = 'mockpay-test';
--   DELETE FROM users WHERE kakao_id IN ('dummy_9001', 'dummy_9002');   -- payment_link는 CASCADE
-- =========================================================
