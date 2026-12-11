-- B2 메인 DB 준비 — 메인 앱이 JPA_DDL=update로 한 번 떠 표를 만든 뒤, 커넥터를 등록하기 전에 한 번 돌린다(테이블 주인 계정).
-- JPA가 못 만드는 것(하트비트 표 · CDC 허락 목록 · 부분 인덱스)과 엔진 스위치(SESSION)를 넣는다. 다시 돌려도 같다.
-- 러닝 DB는 세션 앱이 SQL_INIT_MODE=always로 뜨며 같은 일을 스스로 한다.

\set ON_ERROR_STOP on

CREATE TABLE IF NOT EXISTS cdc_heartbeats (
    created_at timestamp NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_publication WHERE pubname = 'outbox_publication') THEN
        CREATE PUBLICATION outbox_publication FOR TABLE outbox_events, cdc_heartbeats WITH (publish = 'insert');
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_saga_instance_pending_target
    ON saga_instances (saga_type, target_id)
    WHERE state = 'PENDING';

INSERT INTO running_engine_switch (running_engine_switch_id, engine, created_at, updated_at)
VALUES (1, 'SESSION', now() AT TIME ZONE 'Asia/Seoul', now() AT TIME ZONE 'Asia/Seoul')
ON CONFLICT (running_engine_switch_id) DO UPDATE
    SET engine = EXCLUDED.engine, updated_at = EXCLUDED.updated_at;

SELECT engine FROM running_engine_switch;
