-- 2차 캠페인(v2) 합친 회차 시드 — 러너 방과 REST 보기 사용자를 한 번에 만든다.
-- 매칭 흐름(SSE·예약 작업)을 거치지 않고 "시작 시각이 지난 MATCHED 방"과 "끝난 러닝 기록"을 바로 만든다.
-- 회차마다 cleanup-v2.sql로 지운 뒤 새 run_id로 넣는다 — 보기 사용자 기록이 회차마다 쌓이면 두 비교군의 읽기 크기가 달라진다.
-- 사용 예: psql -v run_id=100 -v rooms=260 -v probe_rooms=10 -v viewers=200 -f seed-v2.sql
--
-- 식별자 규칙 — k6(k6/lib/ids.js · msa/k6/lib/ids-v2.js)와 반드시 같아야 한다. run_id는 1~999.
--   러너 u(0부터, 탐침 방 포함 (rooms + probe_rooms) × 4명):
--     user_id           = 00000000-0000-7000-8000-{u를 12자리로}
--     running_room_id   = 900000000 + run_id * 10000  + u / 4
--     running_player_id = 900000000 + run_id * 100000 + u
--   보기 사용자 o(0부터 viewers명), 사용자 번호 500000 + o:
--     user_id           = 00000000-0000-7000-8000-{500000 + o를 12자리로}
--     기록 k(0이 가장 최근, records_per_viewer개)의 방 = 800000000 + run_id * 10000 + k * 1000 + o / 4
--       k = 0 방이 6-1 · 6-2가 보는 결과 방이다(ids-v2.js resultRoomIdOf)
--     running_player_id = 800000000 + run_id * 100000 + k * 10000 + o
--     record_card_id    = 01900000-{run_id 4자리}-7000-8000-{o 12자리} — k = 0 기록에 붙는다
--     사진 id           = 01900000-{run_id 4자리}-7000-900{사진 순서}-{o 12자리} — 짝수 o만 사진 2장
-- 기록 · 조각은 identity 기본값, 구간은 running_split_seq를 쓴다 — 앱이 나중에 받을 번호와 겹치지 않는다.

\set ON_ERROR_STOP on

\if :{?run_id}
\else
  \set run_id 1
\endif
\if :{?rooms}
\else
  \set rooms 1
\endif
\if :{?probe_rooms}
\else
  \set probe_rooms 0
\endif
\if :{?viewers}
\else
  \set viewers 4
\endif
\if :{?tz}
\else
  \set tz 'Asia/Seoul'
\endif
-- 러너 방 목표 — T0 전에 저절로 끝나지 않게 마라톤 거리로 둔다(PREREG 「합친 회차」)
\if :{?target_distance}
\else
  \set target_distance 42195
\endif
\if :{?records_per_viewer}
\else
  \set records_per_viewer 3
\endif
-- 보기 사용자 기록 거리 — 40 m 배수(한 변 = 거리 / 4인 정사각형 경로), 10 m 구간이 거리 / 10개
\if :{?record_meters}
\else
  \set record_meters 3000
\endif
-- 가장 최근 기록 날짜(KST), 이전 기록은 7일씩 앞선다 — rest.js의 7-1 기간(11-01~11-30) 안이어야 한다
\if :{?last_record_day}
\else
  \set last_record_day '2026-11-24'
\endif
-- 하네스 X-App-Version 기본값 — ANDROID 최소 버전이 이보다 높으면 모든 요청이 403이다
\if :{?app_version}
\else
  \set app_version '1.2.0'
\endif

-- 번호 규칙이 겹치지 않는 범위 — 벗어나면 아무것도 넣지 않고 멈춘다
SET lt.run_id = :'run_id';
SET lt.viewers = :'viewers';
SET lt.records_per_viewer = :'records_per_viewer';
SET lt.record_meters = :'record_meters';
DO $$
BEGIN
    IF current_setting('lt.run_id')::int NOT BETWEEN 1 AND 999 THEN
        RAISE EXCEPTION 'run_id는 1~999 — 보기 사용자 신청 번호가 러너 범위(900000000~)와 겹친다';
    END IF;
    IF current_setting('lt.viewers')::int NOT BETWEEN 4 AND 4000 THEN
        RAISE EXCEPTION 'viewers는 4~4000 — 기록 방 번호(k * 1000 + o / 4)가 겹친다';
    END IF;
    IF current_setting('lt.records_per_viewer')::int NOT BETWEEN 1 AND 9 THEN
        RAISE EXCEPTION 'records_per_viewer는 1~9';
    END IF;
    IF current_setting('lt.record_meters')::int % 40 <> 0 THEN
        RAISE EXCEPTION 'record_meters는 40의 배수';
    END IF;
END $$;

BEGIN;

-- (a) 이전 회차가 중간에 끊겨 활성 신청이 남아 있으면 START가 그 신청을 집을 수 있다 — 먼저 닫는다
UPDATE running_players
SET status = 'RUNNING_LEFT_NO_PENALTY',
    deleted_at = now() AT TIME ZONE :'tz',
    updated_at = now() AT TIME ZONE :'tz'
WHERE user_id::text LIKE '00000000-0000-7000-8000-%'
  AND deleted_at IS NULL;

UPDATE running_room_sessions
SET is_connected = false,
    updated_at = now() AT TIME ZONE :'tz'
WHERE user_id::text LIKE '00000000-0000-7000-8000-%'
  AND is_connected;

-- (b) 러너 — 사용자·온보딩은 회차와 무관하게 재사용한다
INSERT INTO users (user_id, email, password_hash, alert_consent, profile_visibility,
                   profile_image_key, background_image_key, introduction, created_at, updated_at)
SELECT ('00000000-0000-7000-8000-' || lpad(u::text, 12, '0'))::uuid,
       'loadtest-' || u || '@loadtest.runiverse',
       NULL, false, 'PUBLIC', NULL, NULL, NULL,
       now() AT TIME ZONE :'tz', now() AT TIME ZONE :'tz'
FROM generate_series(0, (:rooms + :probe_rooms) * 4 - 1) AS u
ON CONFLICT DO NOTHING;

INSERT INTO user_onboardings (user_id, nickname, gender, birthday, avg_pace, weight, height,
                              created_at, updated_at)
SELECT ('00000000-0000-7000-8000-' || lpad(u::text, 12, '0'))::uuid,
       'lt' || lpad(u::text, 6, '0'),
       'MALE', DATE '1995-01-01', 360, 70.0, 175.0,
       now() AT TIME ZONE :'tz', now() AT TIME ZONE :'tz'
FROM generate_series(0, (:rooms + :probe_rooms) * 4 - 1) AS u
ON CONFLICT DO NOTHING;

-- 방·신청·세션은 run_id마다 새로 만든다 — 같은 run_id로 다시 넣으면 PK 충돌로 멈춘다(Redis 키가 남아 있다)
-- 시작 시각을 1분 전으로 둬야 RUNNING_START의 시각 검사를 통과한다
INSERT INTO running_rooms (running_room_id, type, status, start_at, close_at, target_distance,
                           avg_pace, max_player_count, current_player_count,
                           created_at, updated_at, deleted_at)
OVERRIDING SYSTEM VALUE
SELECT 900000000 + :run_id * 10000 + r,
       'MATCH', 'MATCHED',
       now() AT TIME ZONE :'tz' - interval '1 minute', NULL,
       :target_distance, 360, 4, 4,
       now() AT TIME ZONE :'tz', now() AT TIME ZONE :'tz', NULL
FROM generate_series(0, :rooms + :probe_rooms - 1) AS r;

INSERT INTO running_players (running_player_id, user_id, status, start_at, target_distance,
                             avg_pace, desired_player_count, created_at, updated_at, deleted_at)
OVERRIDING SYSTEM VALUE
SELECT 900000000 + :run_id * 100000 + u,
       ('00000000-0000-7000-8000-' || lpad(u::text, 12, '0'))::uuid,
       'JOINED',
       now() AT TIME ZONE :'tz' - interval '1 minute',
       :target_distance, 360, 4,
       now() AT TIME ZONE :'tz', now() AT TIME ZONE :'tz', NULL
FROM generate_series(0, (:rooms + :probe_rooms) * 4 - 1) AS u;

INSERT INTO running_room_sessions (running_room_id, user_id, running_player_id, leave_count,
                                   is_connected, created_at, updated_at)
SELECT 900000000 + :run_id * 10000 + u / 4,
       ('00000000-0000-7000-8000-' || lpad(u::text, 12, '0'))::uuid,
       900000000 + :run_id * 100000 + u,
       0, true,
       now() AT TIME ZONE :'tz', now() AT TIME ZONE :'tz'
FROM generate_series(0, (:rooms + :probe_rooms) * 4 - 1) AS u;

-- (c) 앱 버전 — 행이 없으면 모든 요청이 500이다. 최소 버전이 하네스 헤더보다 높을 때만 낮춘다
INSERT INTO app_versions (platform, minimum_version, latest_version, created_at, updated_at)
VALUES ('ANDROID', :'app_version', :'app_version', now() AT TIME ZONE :'tz', now() AT TIME ZONE :'tz')
ON CONFLICT (platform) DO UPDATE
SET minimum_version = EXCLUDED.minimum_version,
    updated_at = EXCLUDED.updated_at
WHERE string_to_array(app_versions.minimum_version, '.')::int[]
    > string_to_array(EXCLUDED.minimum_version, '.')::int[];

-- (d) 보기 사용자 — 7-1 · 6-1 · 6-2 · 8-1 · 10-11 · 10-9가 비지 않은 결과를 읽게 한다.
-- 닉네임은 러너와 같은 'lt' 접두어라 10-9(q=lt)에 걸린다. 페이스는 330~390초로 퍼뜨린다(10-11 비슷한 페이스)
INSERT INTO users (user_id, email, password_hash, alert_consent, profile_visibility,
                   profile_image_key, background_image_key, introduction, created_at, updated_at)
SELECT ('00000000-0000-7000-8000-' || lpad((500000 + o)::text, 12, '0'))::uuid,
       'loadtest-' || (500000 + o) || '@loadtest.runiverse',
       NULL, false, 'PUBLIC', NULL, NULL, NULL,
       now() AT TIME ZONE :'tz', now() AT TIME ZONE :'tz'
FROM generate_series(0, :viewers - 1) AS o
ON CONFLICT DO NOTHING;

INSERT INTO user_onboardings (user_id, nickname, gender, birthday, avg_pace, weight, height,
                              created_at, updated_at)
SELECT ('00000000-0000-7000-8000-' || lpad((500000 + o)::text, 12, '0'))::uuid,
       'lt' || lpad((500000 + o)::text, 6, '0'),
       CASE WHEN o % 2 = 0 THEN 'MALE' ELSE 'FEMALE' END, DATE '1995-01-01',
       330 + (o % 7) * 10, 70.0, 175.0,
       now() AT TIME ZONE :'tz', now() AT TIME ZONE :'tz'
FROM generate_series(0, :viewers - 1) AS o
ON CONFLICT DO NOTHING;

-- 보기 사용자 × 기록 한 줄마다 방·신청·기록 값을 미리 정한다.
-- 시간은 구간과 같은 규칙(누적 초를 반올림)으로 내야 total_duration = 구간 duration의 합이 된다
CREATE TEMP TABLE lt_viewer_runs ON COMMIT DROP AS
SELECT o,
       k,
       ('00000000-0000-7000-8000-' || lpad((500000 + o)::text, 12, '0'))::uuid AS user_id,
       800000000 + :run_id * 10000 + k * 1000 + o / 4 AS room_id,
       800000000 + :run_id * 100000 + k * 10000 + o AS player_id,
       330 + (o % 7) * 10 AS pace,
       least(4, :viewers - (o / 4) * 4) AS room_players,
       (:'last_record_day'::date - k * 7) + time '06:00' + ((o / 4) % 120) * interval '1 minute' AS start_at,
       round(:record_meters / 10 * (330 + (o % 7) * 10) / 100.0)::int AS duration
FROM generate_series(0, :viewers - 1) AS o,
     generate_series(0, :records_per_viewer - 1) AS k;

-- 같은 방 넷이 같은 시각에 출발한다 — 방 닫힘은 가장 느린 사람 기준
INSERT INTO running_rooms (running_room_id, type, status, start_at, close_at, target_distance,
                           avg_pace, max_player_count, current_player_count,
                           created_at, updated_at, deleted_at)
OVERRIDING SYSTEM VALUE
SELECT room_id, 'MATCH', 'FINISHED', min(start_at), min(start_at) + max(duration) * interval '1 second',
       :record_meters, 360, 4, min(room_players),
       min(start_at) - interval '10 minutes', min(start_at) + max(duration) * interval '1 second', NULL
FROM lt_viewer_runs
GROUP BY room_id;

-- 완주한 신청 — 완주에도 deleted_at이 찍힌다
INSERT INTO running_players (running_player_id, user_id, status, start_at, target_distance,
                             avg_pace, desired_player_count, created_at, updated_at, deleted_at)
OVERRIDING SYSTEM VALUE
SELECT player_id, user_id, 'COMPLETED', start_at, :record_meters, pace, 4,
       start_at - interval '10 minutes',
       start_at + duration * interval '1 second',
       start_at + duration * interval '1 second'
FROM lt_viewer_runs;

INSERT INTO running_room_sessions (running_room_id, user_id, running_player_id, leave_count,
                                   is_connected, created_at, updated_at)
SELECT room_id, user_id, player_id, 0, false,
       start_at - interval '10 minutes', start_at + duration * interval '1 second'
FROM lt_viewer_runs;

-- 칼로리는 10 m에 0.7 kcal, 케이던스 170, 고도·날씨는 고정이다
INSERT INTO running_records (running_room_id, user_id, avg_pace, total_distance, total_duration,
                             avg_cadence, total_elevation_gain, total_calories, gps_track_key,
                             weather_code, temperature, start_at, end_at, created_at)
SELECT room_id, user_id,
       round(duration * 1000.0 / :record_meters)::int,
       :record_meters, duration, 170, 0,
       round(:record_meters / 10 * 0.7)::int,
       'gps-tracks/' || user_id || '/' || room_id || '/' || to_char(start_at, 'YYYYMMDD"T"HH24MISS') || '.json',
       0, 15.0,
       start_at, start_at + duration * interval '1 second',
       start_at + duration * interval '1 second'
FROM lt_viewer_runs;

-- 조각 하나 — 출발점(37.5, 127.0)에서 북 · 동 · 남 · 서로 10 m씩 도는 정사각형, 점 = 구간 수 + 1개.
-- 인코딩 폴리라인(정밀도 5)에서 'Q?' = 북 9, '?U' = 동 11, 'P?' = 남 9, '?T' = 서 11 (1e-5도)
INSERT INTO running_segments (running_record_id, segment_number, route_polyline, created_at)
SELECT rec.running_record_id, 1,
       '_f{cF_ucfW'
           || repeat('Q?', :record_meters / 40) || repeat('?U', :record_meters / 40)
           || repeat('P?', :record_meters / 40) || repeat('?T', :record_meters / 40),
       rec.created_at
FROM lt_viewer_runs v
JOIN running_records rec ON rec.running_room_id = v.room_id AND rec.user_id = v.user_id;

-- 10 m 구간(running-finish.split-distance-meters) — 구간 n은 경계점 n-1 → n, 시간은 누적 초 반올림의 차이다
INSERT INTO running_splits (running_split_id, running_segment_id, split_number, avg_pace, distance,
                            duration, avg_cadence, elevation_change, calories,
                            route_start_index, route_end_index, start_at, end_at, created_at)
SELECT nextval('running_split_seq'), seg.running_segment_id, s.n,
       greatest(1, (s.cum - s.prev_cum) * 100), 10, s.cum - s.prev_cum,
       165 + s.n % 11, NULL,
       (round(s.n * 0.7) - round((s.n - 1) * 0.7))::int,
       s.n - 1, s.n,
       v.start_at + s.prev_cum * interval '1 second',
       v.start_at + s.cum * interval '1 second',
       seg.created_at
FROM lt_viewer_runs v
JOIN running_records rec ON rec.running_room_id = v.room_id AND rec.user_id = v.user_id
JOIN running_segments seg ON seg.running_record_id = rec.running_record_id
CROSS JOIN LATERAL (
    SELECT n,
           round(n * v.pace / 100.0)::int AS cum,
           round((n - 1) * v.pace / 100.0)::int AS prev_cum
    FROM generate_series(1, :record_meters / 10) AS n
) AS s;

-- 기록 카드 — 가장 최근 기록에 하나, 공개. 짝수 o는 사진 2장(7-1이 썸네일), 홀수 o는 사진 없음(7-1이 선 아트)
INSERT INTO record_cards (record_card_id, running_record_id, user_id, visibility, activity_type,
                          base_music_status, base_music_key, memo, display_order, thumbnail_image_key,
                          created_at, updated_at)
SELECT ('01900000-' || lpad(:run_id::text, 4, '0') || '-7000-8000-' || lpad(v.o::text, 12, '0'))::uuid,
       rec.running_record_id, v.user_id, 'PUBLIC', 'DAILY',
       'COMPLETED', 'record-cards/' || v.user_id || '/music/base.mp3',
       '부하 테스트 기록 카드 ' || v.o, 1,
       CASE WHEN v.o % 2 = 0
            THEN 'record-cards/' || v.user_id || '/01900000-' || lpad(:run_id::text, 4, '0') || '-7000-8000-'
                 || lpad(v.o::text, 12, '0') || '/01900000-' || lpad(:run_id::text, 4, '0') || '-7000-9000-'
                 || lpad(v.o::text, 12, '0') || '/photo.jpg'
       END,
       rec.end_at + interval '5 minutes', rec.end_at + interval '5 minutes'
FROM lt_viewer_runs v
JOIN running_records rec ON rec.running_room_id = v.room_id AND rec.user_id = v.user_id
WHERE v.k = 0;

INSERT INTO record_card_images (record_card_image_id, record_card_id, sort_order, image_key, caption,
                                music_status, music_key, created_at, updated_at)
SELECT ('01900000-' || lpad(:run_id::text, 4, '0') || '-7000-900' || i || '-' || lpad(c.o::text, 12, '0'))::uuid,
       c.record_card_id, i,
       'record-cards/' || c.user_id || '/' || c.record_card_id || '/01900000-' || lpad(:run_id::text, 4, '0')
           || '-7000-900' || i || '-' || lpad(c.o::text, 12, '0') || '/photo.jpg',
       '사진 ' || (i + 1),
       'COMPLETED', 'record-cards/' || c.user_id || '/music/image-' || i || '.mp3',
       c.created_at, c.created_at
FROM (
    SELECT card.record_card_id, card.user_id, card.created_at,
           right(card.record_card_id::text, 12)::int AS o
    FROM record_cards card
    WHERE card.record_card_id::text LIKE '01900000-' || lpad(:run_id::text, 4, '0') || '-7000-8000-%'
) AS c
CROSS JOIN generate_series(0, 1) AS i
WHERE c.o % 2 = 0;

-- 친구 — 다른 방의 보기 사용자(o와 o + 4)를 양방향으로 잇는다. 10-11은 친구를 빼고, 10-9는 관계를 붙여 읽는다
INSERT INTO user_relationships (user_id, target_id, type, created_at, updated_at)
SELECT a.user_id, b.user_id, 'FRIEND', now() AT TIME ZONE :'tz', now() AT TIME ZONE :'tz'
FROM generate_series(0, :viewers - 1) AS o
CROSS JOIN LATERAL (VALUES (o, (o + 4) % :viewers), ((o + 4) % :viewers, o)) AS pair(x, y)
CROSS JOIN LATERAL (SELECT ('00000000-0000-7000-8000-' || lpad((500000 + pair.x)::text, 12, '0'))::uuid AS user_id) AS a
CROSS JOIN LATERAL (SELECT ('00000000-0000-7000-8000-' || lpad((500000 + pair.y)::text, 12, '0'))::uuid AS user_id) AS b
WHERE pair.x <> pair.y
ON CONFLICT DO NOTHING;

COMMIT;

SELECT :run_id AS run_id, :rooms AS rooms, :probe_rooms AS probe_rooms,
       (:rooms + :probe_rooms) * 4 AS runners, :viewers AS viewers,
       :viewers * :records_per_viewer AS viewer_records,
       :viewers * :records_per_viewer * (:record_meters / 10) AS viewer_splits;
