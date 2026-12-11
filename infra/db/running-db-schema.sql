-- 러닝 DB(세션 서버, docs/erd.md 7장)를 빈 DB에 처음 만드는 손 SQL. 로컬 · E2E는 JPA가 만들어 이 파일을 쓰지 않는다.
-- 테이블 주인 역할로 이 파일 → running-session-service/src/main/resources/db/running-db-extra.sql 순서로 돌리고, 앱은 JPA_DDL=validate · SQL_INIT_MODE=never로 띄운다.
-- 사용 예: psql -d runiverse_running_session -f infra/db/running-db-schema.sql -f running-session-service/src/main/resources/db/running-db-extra.sql
-- 세션 엔티티가 바뀌면 같이 고친다.

\set ON_ERROR_STOP on

BEGIN;

CREATE TABLE inbox_archived_events (
    kafka_partition integer NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    kafka_offset bigint NOT NULL,
    message_key character varying(64),
    topic character varying(100) NOT NULL,
    error text NOT NULL,
    payload text
);

CREATE TABLE inbox_events (
    created_at timestamp(6) without time zone NOT NULL,
    aggregate_id character varying(64) NOT NULL,
    event_id character varying(64) NOT NULL,
    topic character varying(100) NOT NULL,
    payload jsonb NOT NULL
);

CREATE TABLE outbox_events (
    created_at timestamp(6) without time zone NOT NULL,
    outbox_event_id uuid NOT NULL,
    aggregate_type character varying(50) NOT NULL,
    aggregate_id character varying(64) NOT NULL,
    topic character varying(100) NOT NULL,
    payload jsonb NOT NULL,
    CONSTRAINT ck_outbox_event_aggregate_type CHECK (((aggregate_type)::text = ANY ((ARRAY['RUNNING_ROOM'::character varying, 'USER'::character varying])::text[]))),
    CONSTRAINT ck_outbox_event_topic CHECK (((topic)::text ~ '^(dev|test|prod)\.(running-room\.result|account-cleanup\.completed)$'::text))
);

CREATE SEQUENCE running_combo_seq
    START WITH 1
    INCREMENT BY 100
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

CREATE TABLE running_combos (
    combo_count integer NOT NULL,
    segment_number integer NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    end_at timestamp(6) without time zone NOT NULL,
    running_combo_id bigint NOT NULL,
    running_room_id bigint NOT NULL,
    start_at timestamp(6) without time zone NOT NULL,
    first_user_id uuid NOT NULL,
    second_user_id uuid NOT NULL,
    first_route_polyline text,
    second_route_polyline text,
    CONSTRAINT ck_running_combo_count CHECK ((combo_count >= 1)),
    CONSTRAINT ck_running_combo_period CHECK ((end_at > start_at)),
    CONSTRAINT ck_running_combo_segment_number CHECK ((segment_number >= 1)),
    CONSTRAINT ck_running_combo_users CHECK ((first_user_id < second_user_id))
);

CREATE TABLE running_players (
    weight_kg numeric(4,1),
    cooldown_until timestamp(6) without time zone,
    created_at timestamp(6) without time zone NOT NULL,
    deleted_at timestamp(6) without time zone,
    running_player_id bigint NOT NULL,
    running_room_id bigint NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    nickname character varying(16),
    user_id uuid NOT NULL,
    end_reason character varying(30),
    status character varying(30) NOT NULL,
    profile_image_key character varying(255),
    CONSTRAINT ck_running_player_end_reason CHECK (((end_reason IS NULL) OR ((end_reason)::text = ANY ((ARRAY['COMPLETED'::character varying, 'GOAL_REACHED'::character varying, 'EARLY_FINISH'::character varying, 'FORCE_FINISHED'::character varying, 'NO_SHOW'::character varying, 'LEFT_AFTER_CONFIRM'::character varying, 'ACCOUNT_DELETION'::character varying])::text[])))),
    CONSTRAINT ck_running_player_ended CHECK (((deleted_at IS NULL) = (end_reason IS NULL))),
    CONSTRAINT ck_running_player_profile_cleared CHECK (((deleted_at IS NULL) OR ((nickname IS NULL) AND (profile_image_key IS NULL) AND (weight_kg IS NULL)))),
    CONSTRAINT ck_running_player_status CHECK (((status)::text = ANY ((ARRAY['JOINED'::character varying, 'RUNNING'::character varying, 'COMPLETED'::character varying, 'MATCHED_LEFT_PENALTY'::character varying, 'MATCHED_LEFT_NO_PENALTY'::character varying, 'RUNNING_LEFT_PENALTY'::character varying, 'RUNNING_LEFT_NO_PENALTY'::character varying])::text[])))
);

CREATE TABLE running_records (
    avg_cadence integer,
    avg_pace integer NOT NULL,
    temperature numeric(3,1) NOT NULL,
    total_calories integer NOT NULL,
    total_distance integer NOT NULL,
    total_duration integer NOT NULL,
    total_elevation_gain integer,
    weather_code integer NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    end_at timestamp(6) without time zone NOT NULL,
    running_record_id bigint NOT NULL,
    running_room_id bigint NOT NULL,
    start_at timestamp(6) without time zone NOT NULL,
    user_id uuid NOT NULL,
    gps_track_key character varying(255) NOT NULL,
    CONSTRAINT ck_running_record_avg_cadence CHECK (((avg_cadence IS NULL) OR ((avg_cadence >= 1) AND (avg_cadence <= 300)))),
    CONSTRAINT ck_running_record_avg_pace CHECK (((avg_pace >= 120) AND (avg_pace <= 3600))),
    CONSTRAINT ck_running_record_elevation_gain CHECK (((total_elevation_gain IS NULL) OR ((total_elevation_gain >= 0) AND (total_elevation_gain <= 20000)))),
    CONSTRAINT ck_running_record_period CHECK ((end_at > start_at)),
    CONSTRAINT ck_running_record_total_calories CHECK (((total_calories >= 0) AND (total_calories <= 20000))),
    CONSTRAINT ck_running_record_total_distance CHECK (((total_distance >= 1) AND (total_distance <= 500000))),
    CONSTRAINT ck_running_record_total_duration CHECK (((total_duration >= 1) AND (total_duration <= 86400))),
    CONSTRAINT ck_running_record_weather_code CHECK (((weather_code >= 0) AND (weather_code <= 99)))
);

ALTER TABLE running_records ALTER COLUMN running_record_id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME running_records_running_record_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE running_rooms (
    current_player_count integer NOT NULL,
    early_finish_cooldown_seconds integer NOT NULL,
    leave_cooldown_seconds integer NOT NULL,
    max_player_count integer NOT NULL,
    target_distance integer,
    close_at timestamp(6) without time zone,
    created_at timestamp(6) without time zone NOT NULL,
    force_finish_at timestamp(6) without time zone,
    matching_closed_at timestamp(6) without time zone,
    running_room_id bigint NOT NULL,
    start_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    type character varying(10) NOT NULL,
    status character varying(20) NOT NULL,
    CONSTRAINT ck_running_room_close_at CHECK (((((status)::text = ANY ((ARRAY['FINISHED'::character varying, 'CANCELLED'::character varying])::text[])) AND (close_at IS NOT NULL)) OR (((status)::text <> ALL ((ARRAY['FINISHED'::character varying, 'CANCELLED'::character varying])::text[])) AND (close_at IS NULL)))),
    CONSTRAINT ck_running_room_player_count CHECK (((max_player_count >= 1) AND (current_player_count >= 0) AND (current_player_count <= max_player_count))),
    CONSTRAINT ck_running_room_status CHECK (((status)::text = ANY ((ARRAY['MATCHED'::character varying, 'STARTED'::character varying, 'FINISHED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT ck_running_room_target_distance CHECK (((target_distance >= 1) AND (target_distance <= 500000))),
    CONSTRAINT ck_running_room_type CHECK (((type)::text = ANY ((ARRAY['SOLO'::character varying, 'MATCH'::character varying, 'INVITE'::character varying])::text[])))
);

CREATE TABLE running_segments (
    segment_number integer NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    running_record_id bigint NOT NULL,
    running_segment_id bigint NOT NULL,
    route_polyline text NOT NULL,
    CONSTRAINT ck_running_segment_number CHECK ((segment_number >= 1))
);

ALTER TABLE running_segments ALTER COLUMN running_segment_id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME running_segments_running_segment_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE SEQUENCE running_split_seq
    START WITH 1
    INCREMENT BY 100
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

CREATE TABLE running_splits (
    avg_cadence integer,
    avg_pace integer NOT NULL,
    calories integer NOT NULL,
    distance integer NOT NULL,
    duration integer NOT NULL,
    elevation_change integer,
    route_end_index integer NOT NULL,
    route_start_index integer NOT NULL,
    split_number integer NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    end_at timestamp(6) without time zone NOT NULL,
    running_segment_id bigint NOT NULL,
    running_split_id bigint NOT NULL,
    start_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT ck_running_split_avg_cadence CHECK (((avg_cadence IS NULL) OR ((avg_cadence >= 1) AND (avg_cadence <= 300)))),
    CONSTRAINT ck_running_split_avg_pace CHECK (((avg_pace >= 1) AND (avg_pace <= 86400000))),
    CONSTRAINT ck_running_split_calories CHECK (((calories >= 0) AND (calories <= 20000))),
    CONSTRAINT ck_running_split_distance CHECK (((distance >= 1) AND (distance <= 500000))),
    CONSTRAINT ck_running_split_duration CHECK (((duration >= 1) AND (duration <= 86400))),
    CONSTRAINT ck_running_split_elevation_change CHECK (((elevation_change IS NULL) OR ((elevation_change >= '-10000'::integer) AND (elevation_change <= 10000)))),
    CONSTRAINT ck_running_split_number CHECK ((split_number >= 1)),
    CONSTRAINT ck_running_split_period CHECK ((end_at > start_at)),
    CONSTRAINT ck_running_split_route_range CHECK (((route_start_index >= 0) AND (route_end_index >= route_start_index)))
);

CREATE TABLE scheduled_jobs (
    is_sent boolean NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    execute_at timestamp(6) without time zone NOT NULL,
    scheduled_job_id bigint NOT NULL,
    sent_at timestamp(6) without time zone,
    job_type character varying(50) NOT NULL,
    target_id character varying(100) NOT NULL,
    CONSTRAINT ck_scheduled_job_type CHECK (((job_type)::text = ANY ((ARRAY['RUNNING_READY'::character varying, 'RUNNING_START'::character varying, 'RUNNING_FORCE_FINISH'::character varying])::text[])))
);

ALTER TABLE scheduled_jobs ALTER COLUMN scheduled_job_id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME scheduled_jobs_scheduled_job_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE ONLY inbox_archived_events
    ADD CONSTRAINT inbox_archived_events_pkey PRIMARY KEY (kafka_partition, kafka_offset, topic);

ALTER TABLE ONLY inbox_events
    ADD CONSTRAINT inbox_events_pkey PRIMARY KEY (event_id, topic);

ALTER TABLE ONLY outbox_events
    ADD CONSTRAINT outbox_events_pkey PRIMARY KEY (outbox_event_id);

ALTER TABLE ONLY running_combos
    ADD CONSTRAINT running_combos_pkey PRIMARY KEY (running_combo_id);

ALTER TABLE ONLY running_players
    ADD CONSTRAINT running_players_pkey PRIMARY KEY (running_player_id);

ALTER TABLE ONLY running_records
    ADD CONSTRAINT running_records_pkey PRIMARY KEY (running_record_id);

ALTER TABLE ONLY running_rooms
    ADD CONSTRAINT running_rooms_pkey PRIMARY KEY (running_room_id);

ALTER TABLE ONLY running_segments
    ADD CONSTRAINT running_segments_pkey PRIMARY KEY (running_segment_id);

ALTER TABLE ONLY running_splits
    ADD CONSTRAINT running_splits_pkey PRIMARY KEY (running_split_id);

ALTER TABLE ONLY scheduled_jobs
    ADD CONSTRAINT scheduled_jobs_pkey PRIMARY KEY (scheduled_job_id);

ALTER TABLE ONLY running_combos
    ADD CONSTRAINT uk_running_combo_room_pair_number UNIQUE (running_room_id, first_user_id, second_user_id, segment_number);

ALTER TABLE ONLY running_records
    ADD CONSTRAINT uk_running_record_room_user UNIQUE (running_room_id, user_id);

ALTER TABLE ONLY running_segments
    ADD CONSTRAINT uk_running_segment_record_number UNIQUE (running_record_id, segment_number);

ALTER TABLE ONLY running_splits
    ADD CONSTRAINT uk_running_split_segment_number UNIQUE (running_segment_id, split_number);

ALTER TABLE ONLY scheduled_jobs
    ADD CONSTRAINT uk_scheduled_job UNIQUE (job_type, target_id, execute_at);

CREATE INDEX idx_running_player_room ON running_players USING btree (running_room_id, deleted_at);

CREATE INDEX idx_running_player_user ON running_players USING btree (user_id, deleted_at);

CREATE INDEX idx_scheduled_job_pending ON scheduled_jobs USING btree (is_sent, execute_at);

ALTER TABLE ONLY running_combos
    ADD CONSTRAINT fk_running_combo_room FOREIGN KEY (running_room_id) REFERENCES running_rooms(running_room_id) ON DELETE CASCADE;

ALTER TABLE ONLY running_players
    ADD CONSTRAINT fk_running_player_room FOREIGN KEY (running_room_id) REFERENCES running_rooms(running_room_id);

ALTER TABLE ONLY running_records
    ADD CONSTRAINT fk_running_record_room FOREIGN KEY (running_room_id) REFERENCES running_rooms(running_room_id);

ALTER TABLE ONLY running_segments
    ADD CONSTRAINT fk_running_segment_record FOREIGN KEY (running_record_id) REFERENCES running_records(running_record_id) ON DELETE CASCADE;

ALTER TABLE ONLY running_splits
    ADD CONSTRAINT fk_running_split_segment FOREIGN KEY (running_segment_id) REFERENCES running_segments(running_segment_id) ON DELETE CASCADE;

COMMIT;
