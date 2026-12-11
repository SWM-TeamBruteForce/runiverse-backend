-- 러닝 DB에서 JPA가 만들지 못하는 것 (D-100 · D-103)
-- 로컬 · E2E: 앱이 JPA로 테이블을 만든 뒤 자동으로 돈다(spring.sql.init, SQL_INIT_MODE=always)
-- test · 운영: 손 SQL(테이블)을 먼저 돌린 뒤 이 파일을 사람이 테이블 주인 역할로 psql로 돌린다 — 앱은 돌리지 않는다(SQL_INIT_MODE=never)
-- 몇 번 돌려도 같은 결과다. 문장 구분은 세미콜론 — Spring 스크립트 실행기가 작은따옴표 안은 나누지 않는다

-- CDC 하트비트 — 앱이 쓰지 않아 엔티티가 없다. Debezium heartbeat 쿼리가 한 줄 쓰고 하루 지난 줄을 지운다(erd 「cdc_heartbeats」)
CREATE TABLE IF NOT EXISTS cdc_heartbeats (
    created_at timestamp NOT NULL
);

-- CDC 허락 목록 — 아웃박스와 하트비트 두 테이블, INSERT만 내보낸다(cdc.md 「publication」).
-- 이미 있으면 테이블 목록만 다시 맞춘다 — 테이블을 지웠다 다시 만들면(create-drop) 목록에서 빠지기 때문이다
DO 'BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_publication WHERE pubname = ''outbox_publication'') THEN
        CREATE PUBLICATION outbox_publication FOR TABLE outbox_events, cdc_heartbeats WITH (publish = ''insert'');
    ELSE
        ALTER PUBLICATION outbox_publication SET TABLE outbox_events, cdc_heartbeats;
    END IF;
END';

-- 기록 · 경로 조각 번호는 1,000,000부터 — 메인 사본이 받은 번호를 그대로 넣어도 옛 엔진 번호와 겹치지 않는다(D-90).
-- 아직 그 아래일 때만 올린다 — 이미 올라간 번호를 되돌리면 같은 번호를 다시 내준다
DO 'DECLARE
    seq text;
    last bigint;
BEGIN
    FOREACH seq IN ARRAY ARRAY[
        pg_get_serial_sequence(''running_records'', ''running_record_id''),
        pg_get_serial_sequence(''running_segments'', ''running_segment_id'')]
    LOOP
        EXECUTE format(''SELECT last_value FROM %s'', seq) INTO last;
        IF last < 1000000 THEN
            PERFORM setval(seq, 1000000, false);
        END IF;
    END LOOP;
END';
