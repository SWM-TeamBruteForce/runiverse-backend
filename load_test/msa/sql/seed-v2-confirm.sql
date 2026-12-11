-- B2(분리 뒤) 전용 — seed-v2.sql이 만든 러너 방을 세션에 알린다(README L-01). 메인 DB에서 seed-v2.sql 바로 뒤에 돌린다.
-- 방마다 14-1 방 확정(api-spec 14장)을 메인 아웃박스에 한 줄 쓴다 → Debezium → Kafka → 세션이 러닝 DB에 방을 만든다.
-- 시작 시각이 이미 지난 방이라 세션은 받자마자 READY · START 예약을 돌린다 — k6가 붙기 전에 STARTED다.
-- 사용 예: psql -v run_id=100 -v rooms=250 -v probe_rooms=10 -v kafka_env=test -f seed-v2-confirm.sql
-- kafka_env는 앱의 KAFKA_ENV와 같아야 한다 — 토픽 이름의 접두어다.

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
\if :{?kafka_env}
\else
  \set kafka_env 'test'
\endif

-- 쿨다운 길이는 앱 설정(match.cooldown · running-finish.cooldown)과 같은 1200초다
INSERT INTO outbox_events (outbox_event_id, aggregate_type, aggregate_id, topic, payload, created_at)
SELECT gen_random_uuid(), 'RUNNING_ROOM', room.running_room_id::text,
       :'kafka_env' || '.running-room.confirmed',
       jsonb_build_object(
           'schema_version', 1,
           'event_type', 'ROOM_CONFIRMED',
           'running_room_id', room.running_room_id,
           'room_type', room.type,
           'start_at', to_char(room.start_at, 'YYYY-MM-DD"T"HH24:MI:SS') || '+09:00',
           'matching_closed_at', to_char(room.start_at - interval '10 minutes', 'YYYY-MM-DD"T"HH24:MI:SS') || '+09:00',
           'force_finish_at', to_char(room.start_at + interval '6 hours', 'YYYY-MM-DD"T"HH24:MI:SS') || '+09:00',
           'target_distance', room.target_distance,
           'max_player_count', room.max_player_count,
           'cooldowns', jsonb_build_object('leave_seconds', 1200, 'early_finish_seconds', 1200),
           'players', (
               SELECT jsonb_agg(jsonb_build_object(
                          'user_id', rs.user_id,
                          'running_player_id', rs.running_player_id,
                          'weight_kg', ob.weight,
                          'profile', jsonb_build_object(
                              'nickname', ob.nickname, 'profile_image_key', u.profile_image_key))
                      ORDER BY rs.running_player_id)
               FROM running_room_sessions rs
               JOIN users u ON u.user_id = rs.user_id
               JOIN user_onboardings ob ON ob.user_id = rs.user_id
               WHERE rs.running_room_id = room.running_room_id)),
       now() AT TIME ZONE 'Asia/Seoul'
FROM running_rooms room
WHERE room.running_room_id BETWEEN 900000000 + :run_id * 10000
                               AND 900000000 + :run_id * 10000 + :rooms + :probe_rooms - 1;
