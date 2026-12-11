-- 러닝 세션 분리 — 메인 DB 준비. 이 브랜치를 배포하기 전에 테이블 주인 계정으로 한 번 돌린다. 다시 돌려도 같다.
--   psql … -v env=test -v app_user=<앱 DB 계정> -f main-msa-prepare.sql      (운영은 env=prod)
-- 엔진 스위치는 LEGACY로 넣는다 — 이미 있으면 바꾸지 않는다. 항목별 이유는 docs/operations/maintenance-checklist.md 「전」
\set ON_ERROR_STOP on
\if :{?env}
\else
  \warn 'env(test | prod)를 지정하세요'
  \quit
\endif
\if :{?app_user}
\else
  \warn 'app_user(앱 DB 계정)를 지정하세요'
  \quit
\endif

BEGIN;
-- 트래픽이 있을 때 잠금을 오래 기다리며 뒤 요청을 막지 않는다 — 못 잡으면 실패하고, 다시 돌리면 된다
SET LOCAL lock_timeout = '3s';

-- 아웃박스 CHECK — 이름이 다른 자동 생성 CHECK까지 지우고 다시 건다
DO $$
DECLARE c record;
BEGIN
    FOR c IN SELECT conname FROM pg_constraint
             WHERE conrelid = 'outbox_events'::regclass AND contype = 'c'
               AND pg_get_constraintdef(oid) ~ '(aggregate_type|topic)'
    LOOP
        EXECUTE format('ALTER TABLE outbox_events DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;
ALTER TABLE outbox_events ADD CONSTRAINT ck_outbox_event_aggregate_type
    CHECK (aggregate_type IN ('RECORD_CARD', 'RUNNING_ROOM', 'USER'));
SELECT format('ALTER TABLE outbox_events ADD CONSTRAINT ck_outbox_event_topic CHECK (topic ~ %L)',
    '^' || :'env' || '\.(record-card\.music\.requested|running-room\.confirmed|user\.changed|account-cleanup\.requested)$')
\gexec

CREATE TABLE IF NOT EXISTS running_engine_switch (
    running_engine_switch_id smallint    NOT NULL PRIMARY KEY,
    engine                   varchar(20) NOT NULL,
    created_at               timestamp   NOT NULL,
    updated_at               timestamp   NOT NULL,
    CONSTRAINT ck_running_engine_switch_single_row CHECK (running_engine_switch_id = 1),
    CONSTRAINT ck_running_engine_switch_engine CHECK (engine IN ('LEGACY', 'SESSION'))
);
INSERT INTO running_engine_switch (running_engine_switch_id, engine, created_at, updated_at)
VALUES (1, 'LEGACY', now() AT TIME ZONE 'Asia/Seoul', now() AT TIME ZONE 'Asia/Seoul')
ON CONFLICT (running_engine_switch_id) DO NOTHING;

CREATE TABLE IF NOT EXISTS inbox_archived_events (
    topic           varchar(100) NOT NULL,
    kafka_partition int          NOT NULL,
    kafka_offset    bigint       NOT NULL,
    message_key     varchar(64),
    payload         text,
    error           text         NOT NULL,
    created_at      timestamp    NOT NULL,
    CONSTRAINT pk_inbox_archived_events PRIMARY KEY (topic, kafka_partition, kafka_offset)
);

CREATE TABLE IF NOT EXISTS saga_instances (
    saga_id       uuid         NOT NULL PRIMARY KEY,
    saga_type     varchar(50)  NOT NULL,
    target_id     varchar(64)  NOT NULL,
    state         varchar(20)  NOT NULL,
    attempts      int          NOT NULL,
    next_retry_at timestamp,
    last_error    varchar(500),
    created_at    timestamp    NOT NULL,
    updated_at    timestamp    NOT NULL,
    CONSTRAINT ck_saga_instance_type CHECK (saga_type IN ('ACCOUNT_DELETION')),
    CONSTRAINT ck_saga_instance_state CHECK (state IN ('PENDING', 'COMPLETED')),
    CONSTRAINT ck_saga_instance_attempts CHECK (attempts >= 1),
    CONSTRAINT ck_saga_instance_next_retry CHECK ((state = 'PENDING') = (next_retry_at IS NOT NULL))
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_saga_instance_pending_target
    ON saga_instances (saga_type, target_id) WHERE state = 'PENDING';

ALTER TABLE scheduled_jobs ADD COLUMN IF NOT EXISTS failed_attempts int NOT NULL DEFAULT 0;
-- 2컬럼 UNIQUE면 3컬럼으로 — 강제 종료 다시 걸기의 새 행 INSERT가 실패한다
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_constraint
               WHERE conrelid = 'scheduled_jobs'::regclass AND conname = 'uk_scheduled_job'
                 AND pg_get_constraintdef(oid) = 'UNIQUE (job_type, target_id)') THEN
        ALTER TABLE scheduled_jobs DROP CONSTRAINT uk_scheduled_job;
        ALTER TABLE scheduled_jobs ADD CONSTRAINT uk_scheduled_job UNIQUE (job_type, target_id, execute_at);
    END IF;
END $$;

GRANT SELECT ON running_engine_switch TO :"app_user";
GRANT SELECT, INSERT ON inbox_archived_events TO :"app_user";
GRANT SELECT, INSERT, UPDATE ON saga_instances TO :"app_user";
COMMIT;

-- 확인 — 엔진 LEGACY, 나머지는 모두 t여야 한다
SELECT engine FROM running_engine_switch;
SELECT has_table_privilege(:'app_user', 'running_engine_switch', 'SELECT')       AS switch_ok,
       has_table_privilege(:'app_user', 'inbox_archived_events', 'INSERT')       AS archive_ok,
       has_table_privilege(:'app_user', 'saga_instances', 'INSERT, UPDATE')      AS saga_ok,
       EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_name = 'scheduled_jobs' AND column_name = 'failed_attempts') AS job_ok;
