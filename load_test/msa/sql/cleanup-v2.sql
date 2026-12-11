-- v2 시드와 회차가 만든 데이터를 전부 지운다 — seed-v2.sql의 식별자 범위만 건드린다.
-- 방·신청은 800000000 이상(보기 사용자 800…, 러너 900…), 사용자는 00000000-0000-7000-8000- 접두어다.
-- 옛 캠페인(cleanup.sql)의 범위(900000000 이상)도 함께 덮는다.
-- Redis 키는 여기서 지우지 않는다 — 회차마다 FLUSHALL(PREREG 「실행 규칙」 14).

\set ON_ERROR_STOP on

BEGIN;

-- 카드 이력은 FK가 없어 사용자로 지운다. 사진 → 카드 순
DELETE FROM record_card_histories WHERE user_id::text LIKE '00000000-0000-7000-8000-%';
DELETE FROM record_card_images
WHERE record_card_id IN (
    SELECT record_card_id FROM record_cards WHERE user_id::text LIKE '00000000-0000-7000-8000-%'
);
DELETE FROM record_cards WHERE user_id::text LIKE '00000000-0000-7000-8000-%';

DELETE FROM running_combos WHERE running_room_id >= 800000000;

-- 구간은 경로 조각에, 조각은 기록에 붙는다 — 자식부터 지운다
DELETE FROM running_splits
WHERE running_segment_id IN (
    SELECT running_segment_id FROM running_segments
    WHERE running_record_id IN (
        SELECT running_record_id FROM running_records WHERE running_room_id >= 800000000
    )
);

DELETE FROM running_segments
WHERE running_record_id IN (
    SELECT running_record_id FROM running_records WHERE running_room_id >= 800000000
);

DELETE FROM running_records WHERE running_room_id >= 800000000;
DELETE FROM running_room_sessions WHERE running_room_id >= 800000000;
DELETE FROM running_rooms WHERE running_room_id >= 800000000;
DELETE FROM running_players WHERE running_player_id >= 800000000;

-- B2의 방 확정(보낸 것) · 참가자 결과(받은 것). 지우는 것은 CDC로 나가지 않는다 — A′에는 지울 줄이 없다
DELETE FROM outbox_events
WHERE topic LIKE '%.running-room.confirmed' AND aggregate_id ~ '^[0-9]+$' AND aggregate_id::bigint >= 800000000;
DELETE FROM inbox_events
WHERE topic LIKE '%.running-room.result' AND aggregate_id ~ '^[0-9]+$' AND aggregate_id::bigint >= 800000000;

DELETE FROM user_relationships
WHERE user_id::text LIKE '00000000-0000-7000-8000-%'
   OR target_id::text LIKE '00000000-0000-7000-8000-%';
DELETE FROM user_onboardings WHERE user_id::text LIKE '00000000-0000-7000-8000-%';
DELETE FROM users WHERE user_id::text LIKE '00000000-0000-7000-8000-%';

COMMIT;
