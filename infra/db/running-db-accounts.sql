-- 러닝 DB 계정 — running-db-schema.sql · running-db-extra.sql 다음에 테이블 주인으로 돌린다. 다시 돌려도 같다.
-- app_password(세션 앱 계정 runiverse_session)는 꼭, debezium_password는 debezium 계정이 없을 때만 필요하다.
\set ON_ERROR_STOP on
\if :{?app_password}
\else
  \warn 'app_password를 지정하세요'
  \quit
\endif
\if :{?debezium_password}
\else
  \set debezium_password ''
\endif

SELECT NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'runiverse_session') AS need_app,
       NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'debezium')          AS need_debezium,
       EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'rds_replication')       AS is_rds \gset

\if :need_app
  CREATE ROLE runiverse_session LOGIN;
\endif
ALTER ROLE runiverse_session PASSWORD :'app_password';
\if :need_debezium
  CREATE ROLE debezium LOGIN PASSWORD :'debezium_password';
  \if :is_rds
    GRANT rds_replication TO debezium;
  \else
    ALTER ROLE debezium REPLICATION;
  \endif
\endif

-- 세션 앱 — 표를 만들거나 고치지 않는다. cdc_heartbeats는 나이 게이지로 읽기만 한다(D-134)
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO runiverse_session;
REVOKE INSERT, UPDATE, DELETE ON cdc_heartbeats FROM runiverse_session;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO runiverse_session;

-- Debezium(cdc.md 「Postgres 쪽」)
GRANT SELECT ON outbox_events TO debezium;
GRANT SELECT, INSERT, DELETE ON cdc_heartbeats TO debezium;

-- 확인 — 표 11개, 나머지는 모두 t
SELECT (SELECT count(*) FROM pg_tables WHERE schemaname = 'public')                        AS tables,
       has_table_privilege('runiverse_session', 'running_rooms', 'INSERT')                 AS app_ok,
       NOT has_table_privilege('runiverse_session', 'cdc_heartbeats', 'INSERT')            AS heartbeat_read_only,
       has_table_privilege('debezium', 'outbox_events', 'SELECT')                          AS debezium_ok,
       EXISTS (SELECT 1 FROM pg_publication WHERE pubname = 'outbox_publication')          AS publication_ok;
