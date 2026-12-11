-- 합친 회차 무결성 검사 (PREREG 「실행 규칙」 19) — 끝내기 방만 본다. 읽기 전용.
-- 상시 · 탐침 방은 끝내지 않으므로 STARTED로 남는 게 맞다 — 걸지 않고 개수만 적는다.
-- 사용 예: psql -v run_id=100 -v finish_rooms=100 -v rooms=250 -v probe_rooms=10 -f integrity-v2.sql > integrity.txt
--
-- 출력은 '종류|값…' 한 줄씩이다 — analyze/combined.py가 읽는다.
--   record_count_mismatch|user_id|기록 수      기록이 1건이 아닌 끝내기 러너
--   room_not_closed|room_id|status             FINISHED가 아닌 끝내기 방
--   player_still_active|room_id|user_id|status JOINED · RUNNING으로 남은 끝내기 참가자
--   split_mismatch|record_id|user_id|거리|구간 수  구간 수 ≠ 거리 / split_m, 또는 거리가 split_m 배수가 아님
--   has_record|user_id                          기록이 있는 끝내기 러너 — ack 목록과 견줘 I1을 낸다
--   info|…                                      상시 · 탐침 방 상태(판정 안 함)
--   summary|…                                   한 줄 요약. pass는 여기서 보는 항목만이다 — I1 · S3 트랙 · I2 · I3은 따로
-- 식별자 규칙은 seed-v2.sql과 같다: 방 = 900000000 + run_id * 10000 + r, 사용자 u는 방 u / 4.

\set ON_ERROR_STOP on
\pset format unaligned
\pset tuples_only on
\pset fieldsep '|'
\pset footer off

\if :{?run_id}
\else
  \echo 'run_id를 지정하세요'
  \quit
\endif
\if :{?finish_rooms}
\else
  \echo 'finish_rooms를 지정하세요'
  \quit
\endif
\if :{?rooms}
\else
  \echo 'rooms를 지정하세요'
  \quit
\endif
\if :{?probe_rooms}
\else
  \set probe_rooms 0
\endif
-- running-finish.split-distance-meters — 총거리는 이 값의 배수로 잘리고 구간 수 = 거리 / 이 값이다
\if :{?split_m}
\else
  \set split_m 10
\endif

CREATE TEMP TABLE lt_finishers AS
SELECT u,
       ('00000000-0000-7000-8000-' || lpad(u::text, 12, '0'))::uuid AS user_id,
       900000000 + :run_id * 10000 + u / 4 AS room_id,
       900000000 + :run_id * 100000 + u AS player_id
FROM generate_series(0, :finish_rooms * 4 - 1) AS u;

CREATE TEMP TABLE lt_finisher_records AS
SELECT f.user_id, f.room_id, rec.running_record_id, rec.total_distance
FROM lt_finishers f
JOIN running_records rec ON rec.running_room_id = f.room_id AND rec.user_id = f.user_id;

SELECT 'record_count_mismatch', f.user_id, count(r.running_record_id)
FROM lt_finishers f
LEFT JOIN lt_finisher_records r ON r.user_id = f.user_id
GROUP BY f.user_id
HAVING count(r.running_record_id) <> 1
ORDER BY f.user_id;

SELECT 'room_not_closed', room.running_room_id, room.status
FROM running_rooms room
WHERE room.running_room_id IN (SELECT DISTINCT room_id FROM lt_finishers)
  AND room.status <> 'FINISHED'
ORDER BY room.running_room_id;

SELECT 'player_still_active', f.room_id, f.user_id, p.status
FROM lt_finishers f
JOIN running_players p ON p.running_player_id = f.player_id
WHERE p.status IN ('JOINED', 'RUNNING')
ORDER BY f.user_id;

SELECT 'split_mismatch', r.running_record_id, r.user_id, r.total_distance, count(sp.running_split_id)
FROM lt_finisher_records r
LEFT JOIN running_segments seg ON seg.running_record_id = r.running_record_id
LEFT JOIN running_splits sp ON sp.running_segment_id = seg.running_segment_id
GROUP BY r.running_record_id, r.user_id, r.total_distance
HAVING count(sp.running_split_id) <> r.total_distance / :split_m
    OR r.total_distance % :split_m <> 0
ORDER BY r.running_record_id;

SELECT DISTINCT 'has_record', user_id FROM lt_finisher_records ORDER BY 2;

-- 상시 · 탐침 방 — 보고만. 기록이 있으면 T0 전에 저절로 끝났다(시드 목표 거리 확인)
SELECT 'info', 'other_rooms_by_status', room.status, count(*)
FROM running_rooms room
WHERE room.running_room_id BETWEEN 900000000 + :run_id * 10000 + :finish_rooms
                               AND 900000000 + :run_id * 10000 + :rooms + :probe_rooms - 1
GROUP BY room.status
ORDER BY room.status;

SELECT 'info', 'other_rooms_records', count(*)
FROM running_records rec
WHERE rec.running_room_id BETWEEN 900000000 + :run_id * 10000 + :finish_rooms
                              AND 900000000 + :run_id * 10000 + :rooms + :probe_rooms - 1;

WITH counts AS (
    SELECT
        (SELECT count(*) FROM lt_finishers) AS finishers,
        (SELECT count(DISTINCT user_id) FROM lt_finisher_records) AS with_record,
        (SELECT count(*) FROM (
            SELECT f.user_id FROM lt_finishers f
            LEFT JOIN lt_finisher_records r ON r.user_id = f.user_id
            GROUP BY f.user_id HAVING count(r.running_record_id) <> 1) x) AS record_count_mismatch,
        (SELECT count(*) FROM running_rooms
         WHERE running_room_id IN (SELECT DISTINCT room_id FROM lt_finishers)
           AND status <> 'FINISHED') AS rooms_not_closed,
        (SELECT count(*) FROM lt_finishers f JOIN running_players p ON p.running_player_id = f.player_id
         WHERE p.status IN ('JOINED', 'RUNNING')) AS players_still_active,
        (SELECT count(*) FROM (
            SELECT r.running_record_id FROM lt_finisher_records r
            LEFT JOIN running_segments seg ON seg.running_record_id = r.running_record_id
            LEFT JOIN running_splits sp ON sp.running_segment_id = seg.running_segment_id
            GROUP BY r.running_record_id, r.total_distance
            HAVING count(sp.running_split_id) <> r.total_distance / :split_m
                OR r.total_distance % :split_m <> 0) y) AS split_mismatch
)
SELECT 'summary',
       'run_id=' || :run_id,
       'finishers=' || finishers,
       'with_record=' || with_record,
       'record_count_mismatch=' || record_count_mismatch,
       'rooms_not_closed=' || rooms_not_closed,
       'players_still_active=' || players_still_active,
       'split_mismatch=' || split_mismatch,
       'pass=' || (record_count_mismatch = 0 AND rooms_not_closed = 0
                   AND players_still_active = 0 AND split_mismatch = 0)
FROM counts;
