-- 메인 DB의 러닝 세션 분리(M2) 준비 — 앱이 기동하며 표를 만든 뒤(create-drop) run-e2e.sh가 돌린다.
-- test · 운영은 같은 일을 손 SQL로 한다(docs/operations/maintenance-checklist.md).
-- 부하 테스트 smoke가 스택을 남겨(KEEP_STACK=1) 다시 돌 때도 넣으므로 다시 돌려도 같다

-- CDC 하트비트 — 엔티티가 없어 JPA가 만들지 않는다(erd 「cdc_heartbeats」). 없으면 메인 커넥터의 heartbeat 쿼리가 실패한다
CREATE TABLE IF NOT EXISTS cdc_heartbeats (
    created_at timestamp NOT NULL
);

-- 엔진 스위치(D-102) — 운영 기본값은 LEGACY(또는 행 없음)다. 값은 run-e2e.sh가 E2E_ENGINE으로 넘긴다(psql 변수 engine) —
-- SESSION은 방 확정이 세션까지 가는지, LEGACY는 지금 운영 모양(세션 앱 없음)을 본다
INSERT INTO running_engine_switch (running_engine_switch_id, engine, created_at, updated_at)
VALUES (1, :'engine', now() AT TIME ZONE 'Asia/Seoul', now() AT TIME ZONE 'Asia/Seoul')
ON CONFLICT (running_engine_switch_id) DO UPDATE
    SET engine = EXCLUDED.engine, updated_at = EXCLUDED.updated_at;

-- 탈퇴 saga(D-89) — 끝나지 않은 건은 (saga_type, target_id)마다 하나다. 부분 인덱스라 JPA가 만들지 못한다(erd 「saga_instances」).
-- 같은 사용자의 탈퇴 접수가 겹쳐도 saga가 둘 생기지 않게 막는 마지막 줄이다 — 앱은 사용자 잠금으로 먼저 줄 세운다
CREATE UNIQUE INDEX IF NOT EXISTS uk_saga_instance_pending_target
    ON saga_instances (saga_type, target_id)
    WHERE state = 'PENDING';
