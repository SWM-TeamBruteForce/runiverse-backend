-- B2(분리 뒤) 전용 — 러닝 DB에서 v2 시드 · 회차가 만든 것을 지운다(README L-03). 메인 DB는 cleanup-v2.sql이 지운다.
-- B2는 스냅샷 복원을 쓰지 않는다 — CDC 슬롯 위치가 DB와 어긋난다. 번호(IDENTITY · 시퀀스)도 되감지 않는다(D-90).
-- 순서: 메인 결과 컨슈머 지연 0 → 무결성 검사 → 이 파일과 cleanup-v2.sql → 두 Redis FLUSHALL(PREREG 「실행 규칙」 14).
-- 방 번호 800000000 이상만 건드린다(cleanup-v2.sql과 같은 범위). inbox_archived_events는 지우지 않는다 — 있으면 원인을 먼저 본다.

\set ON_ERROR_STOP on

BEGIN;

-- 조각 · 구간 · 콤보는 CASCADE로 함께 지워진다
DELETE FROM running_records WHERE running_room_id >= 800000000;
DELETE FROM running_players WHERE running_room_id >= 800000000;
DELETE FROM running_rooms WHERE running_room_id >= 800000000;

-- 남은 강제 종료 예약이 다음 회차에 돌지 않게 한다 — target_id는 방 번호다
DELETE FROM scheduled_jobs WHERE target_id ~ '^[0-9]+$' AND target_id::bigint >= 800000000;

-- 이미 보낸 줄이다 — 지우는 것은 CDC로 나가지 않는다(publication이 insert만)
DELETE FROM outbox_events
WHERE aggregate_type = 'RUNNING_ROOM' AND aggregate_id ~ '^[0-9]+$' AND aggregate_id::bigint >= 800000000;
DELETE FROM inbox_events
WHERE topic LIKE '%.running-room.confirmed' AND aggregate_id ~ '^[0-9]+$' AND aggregate_id::bigint >= 800000000;

COMMIT;

-- 다음 회차 관문 — 셋 다 0이어야 한다
SELECT (SELECT count(*) FROM running_rooms) AS rooms,
       (SELECT count(*) FROM scheduled_jobs WHERE NOT is_sent) AS pending_jobs,
       (SELECT count(*) FROM inbox_archived_events) AS archived_events;
