# 점검 체크리스트

앱 서버를 **모두** 내리거나 오래 멈추는 작업 때 따른다 — 손으로 하는 DDL, Redis 교체, 긴급 점검, 인스턴스 전체 교체. 한 대씩 바꾸는 롤링 배포는 해당하지 않는다 — 롤링 배포라도 배포 전 손 DDL은 「전」 첫 항목을 따른다. 규칙의 이유는 [msa/platform.md](../msa/platform.md) 「Redis」, 강제 종료 동작은 [msa/decisions.md](../msa/decisions.md) D-83 결정 3 '상한'.

주소 · 계정 · 비밀값은 여기에 적지 않는다. SQL은 운영 DB가 UTC라 시각을 쓰지 않고 상태로만 본다.

## 전

- [ ] **배포 전에 손으로 할 DDL이 있는가** — PR 본문 「배포」 칸을 본다. 있으면 앱보다 먼저 적용한다(새 코드가 옛 스키마에서 돌면 실패하는 경우가 있다).
  - 2026-11-30 `scheduled_jobs` UNIQUE를 `(job_type, target_id, execute_at)`으로 — 옛 2컬럼 UNIQUE면 강제 종료 다시 걸기의 새 행 INSERT가 실패한다([erd.md](../erd.md) `scheduled_jobs`).
    ```sql
    -- 지금 정의 확인
    SELECT conname, pg_get_constraintdef(oid)
    FROM pg_constraint
    WHERE conrelid = 'scheduled_jobs'::regclass AND contype = 'u';

    -- UNIQUE (job_type, target_id)이면 바꾼다 — 한 트랜잭션이라 UNIQUE가 없는 순간이 없다
    BEGIN;
    ALTER TABLE scheduled_jobs DROP CONSTRAINT uk_scheduled_job;
    ALTER TABLE scheduled_jobs ADD CONSTRAINT uk_scheduled_job UNIQUE (job_type, target_id, execute_at);
    COMMIT;
    ```
    되돌릴 때는 코드만 되돌린다 — 다시 건 행이 생긴 뒤에는 2컬럼 UNIQUE를 다시 걸 수 없다.
  - 2026-12-03 러닝 세션 분리 M2 — 메인 아웃박스 CHECK 넓히기 + 엔진 스위치 표(`LEGACY` 행). CHECK가 좁으면 닉네임 · 프로필 사진 변경이 아웃박스 INSERT에서 롤백돼 500이다. 스위치 행이 없어도 `LEGACY`로 읽지만, 값을 바꿀 자리가 있게 행을 넣어 둔다([erd.md](../erd.md) `outbox_events` · `running_engine_switch`, [msa/decisions.md](../msa/decisions.md) D-108). 토픽 접두어는 그 환경(`test` 또는 `prod`) 하나로만 좁힌다.
    ```sql
    -- 지금 정의 확인
    SELECT conname, pg_get_constraintdef(oid)
    FROM pg_constraint
    WHERE conrelid = 'outbox_events'::regclass AND contype = 'c';

    BEGIN;
    ALTER TABLE outbox_events DROP CONSTRAINT ck_outbox_event_aggregate_type;
    ALTER TABLE outbox_events ADD CONSTRAINT ck_outbox_event_aggregate_type
        CHECK (aggregate_type IN ('RECORD_CARD', 'RUNNING_ROOM', 'USER'));
    ALTER TABLE outbox_events DROP CONSTRAINT ck_outbox_event_topic;
    -- test 서버는 '^test\.' — 운영은 '^prod\.'
    ALTER TABLE outbox_events ADD CONSTRAINT ck_outbox_event_topic
        CHECK (topic ~ '^prod\.(record-card\.music\.requested|running-room\.confirmed|user\.changed)$');

    CREATE TABLE running_engine_switch (
        running_engine_switch_id smallint    NOT NULL PRIMARY KEY,
        engine                   varchar(20) NOT NULL,
        created_at               timestamp   NOT NULL,
        updated_at               timestamp   NOT NULL,
        CONSTRAINT ck_running_engine_switch_single_row CHECK (running_engine_switch_id = 1),
        CONSTRAINT ck_running_engine_switch_engine CHECK (engine IN ('LEGACY', 'SESSION'))
    );
    -- 저장 시각은 KST 벽시계다(운영 DB는 UTC)
    INSERT INTO running_engine_switch (running_engine_switch_id, engine, created_at, updated_at)
    VALUES (1, 'LEGACY', now() AT TIME ZONE 'Asia/Seoul', now() AT TIME ZONE 'Asia/Seoul');
    COMMIT;

    -- 앱 계정이 읽을 수 있는지 — 다른 계정으로 만들었으면 GRANT SELECT가 필요하다
    SELECT has_table_privilege('<앱 DB 계정>', 'running_engine_switch', 'SELECT');
    ```
    되돌릴 때는 코드만 되돌린다 — 넓힌 CHECK와 스위치 표는 옛 코드에 영향이 없다.
  - (같은 배포) **토픽 `{env}.user.changed`와 Debezium 쓰기 권한을 배포 전에 만든다**(D-116) — 메인은 엔진 스위치와 상관없이 닉네임 · 프로필 사진을 바꿀 때마다 이 토픽으로 아웃박스 행을 쓴다. 토픽 자동 생성이 꺼져 있고 Debezium 계정에 `CREATE`가 없어, 토픽이 없으면 커넥터가 그 행에서 멈추고 **같은 커넥터의 음악 요청까지 함께 멈춘다**(슬롯에 WAL이 쌓인다). E2E는 `kafka-init`이 미리 만들어 이 문제가 보이지 않는다. 파티션 3(E2E와 같음), 보관 7일, `delete`. 권한: `{env}.debezium`에 그 토픽 `WRITE` `DESCRIBE`([msa/platform.md](../msa/platform.md) 「새 이름」). 받는 세션은 M5부터라 그때까지는 토픽에 쌓였다가 지워진다. `{env}.running-room.confirmed`는 엔진 스위치를 `SESSION`으로 바꾸기 전에 같은 방식으로 만든다.
  - (결과 받기 코드가 들어가는 배포) 러닝 세션 분리 M2 — 메인 보관 표 `inbox_archived_events`. 결과 리스너를 켜기 전에만 있으면 되지만, 배포와 함께 넣어 둔다([erd.md](../erd.md) `inbox_archived_events (… — 메인)`, [msa/decisions.md](../msa/decisions.md) D-110).
    ```sql
    CREATE TABLE inbox_archived_events (
        topic           varchar(100) NOT NULL,
        kafka_partition int          NOT NULL,
        kafka_offset    bigint       NOT NULL,
        message_key     varchar(64),
        payload         text,
        error           text         NOT NULL,
        created_at      timestamp    NOT NULL,
        CONSTRAINT pk_inbox_archived_events PRIMARY KEY (topic, kafka_partition, kafka_offset)
    );

    -- 다른 계정으로 만들었으면 앱 계정에 INSERT · SELECT를 준다
    SELECT has_table_privilege('<앱 DB 계정>', 'inbox_archived_events', 'INSERT');
    ```
    되돌릴 때는 코드만 되돌린다 — 표는 옛 코드에 영향이 없다.
  - (heartbeat 나이 게이지가 들어가는 배포, D-129) 메인 앱 DB 계정이 `cdc_heartbeats`를 읽을 수 있어야 한다 — 손으로 만든 표라 만든 계정의 것이다. 권한을 준 뒤 `CDC_HEARTBEAT_MONITOR_ENABLED=true`로 켠다(기본 꺼짐, 꺼져 있으면 게이지가 NaN). 같은 배포에 Grafana 알람 `runiverse.cdc.heartbeat.age` · 세션 방 확정 지연(metrics-convention 「알람」)을 건다.
    ```sql
    GRANT SELECT ON cdc_heartbeats TO <앱 계정>;
    -- 확인: 앱 계정으로 1분 이내 시각이 나오면 끝
    SELECT max(created_at) FROM cdc_heartbeats;
    ```
  - (러닝 DB 커넥터가 붙은 뒤 세션 앱 배포, D-134) 세션 앱 계정이 러닝 DB `cdc_heartbeats`를 읽을 수 있어야 한다. 권한을 준 뒤 세션 앱에 `CDC_HEARTBEAT_MONITOR_ENABLED=true`로 켠다(기본 꺼짐). 같은 배포에 Grafana 알람 `runiverse.cdc.heartbeat.age{application="running-session-service"}`를 걸고, 메인 쪽 규칙도 `application="running-service"`로 좁혔는지 본다(metrics-convention 「알람」).
    ```sql
    -- 러닝 DB에서
    GRANT SELECT ON cdc_heartbeats TO <세션 앱 계정>;
    -- 확인: 세션 앱 계정으로 1분 이내 시각이 나오면 끝
    SELECT max(created_at) FROM cdc_heartbeats;
    ```
  - (마감 예약 ① 코드가 들어가는 배포, D-128) 메인 `scheduled_jobs`에 `failed_attempts` 컬럼. 엔티티가 매핑해 **컬럼이 없으면 예약 저장 · 조회 · 실행이 모두 실패한다** — 모집 마감 · 시작 · 강제 종료가 멈춘다. 기본값이 있어 옛 앱이 함께 돌아도 된다. 같은 배포에 Grafana 알람 `runiverse.scheduling.jobs.stuck` · `runiverse.match.close.overdue`(metrics-convention 「알람」)를 건다.
    ```sql
    ALTER TABLE scheduled_jobs ADD COLUMN failed_attempts int NOT NULL DEFAULT 0;
    -- 확인: 0행이면 끝
    SELECT count(*) FROM scheduled_jobs WHERE failed_attempts <> 0;
    ```
  - (탈퇴 saga 접수 코드가 들어가는 배포) 러닝 세션 분리 M3 — 메인 진행표 `saga_instances`(+ 부분 유니크 인덱스)와 아웃박스 토픽 CHECK에 `account-cleanup.requested`. 엔진 스위치가 `LEGACY`면 쓰지 않지만, 탈퇴 처리 중 검사(로그인 · 재발급 · 자리)가 스위치와 상관없이 이 표를 읽어 **표가 없으면 로그인이 500이다** — 배포 전에 만든다([erd.md](../erd.md) `saga_instances` · `outbox_events`, [msa/decisions.md](../msa/decisions.md) D-125). 토픽 접두어는 그 환경 하나로만 좁힌다.
    ```sql
    BEGIN;
    CREATE TABLE saga_instances (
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
    CREATE UNIQUE INDEX uk_saga_instance_pending_target
        ON saga_instances (saga_type, target_id)
        WHERE state = 'PENDING';

    ALTER TABLE outbox_events DROP CONSTRAINT ck_outbox_event_topic;
    -- test 서버는 '^test\.' — 운영은 '^prod\.'
    ALTER TABLE outbox_events ADD CONSTRAINT ck_outbox_event_topic
        CHECK (topic ~ '^prod\.(record-card\.music\.requested|running-room\.confirmed|user\.changed|account-cleanup\.requested)$');
    COMMIT;

    -- 다른 계정으로 만들었으면 앱 계정에 SELECT · INSERT · UPDATE를 준다
    SELECT has_table_privilege('<앱 DB 계정>', 'saga_instances', 'INSERT');
    ```
    되돌릴 때는 코드만 되돌린다 — 표와 넓힌 CHECK는 옛 코드에 영향이 없다. 토픽 `{env}.account-cleanup.requested`(파티션 3, 보관 7일, `delete`)와 Debezium `WRITE` `DESCRIBE`는 엔진 스위치를 `SESSION`으로 바꾸기 전에 만든다 — 스위치가 `LEGACY`면 이 토픽으로 쓰지 않는다.
- [ ] **메인 결과 리스너를 켜는 배포면 순서를 지킨다** — `kafka.consumer.running-result.enabled`(기본 꺼짐)를 켜기 전에 아래가 모두 끝나 있어야 한다(D-110). `missing-topics-fatal=true`라 토픽이 없으면 앱이 뜨지 않는다.
  1. 토픽 `{env}.running-room.result`(파티션 3 — 만든 뒤 늘리지 않는다, D-115)와 권한 — 메인 계정에 그 토픽 `READ` `DESCRIBE`, 그룹 `{env}.running-service.running-room-result` `READ`([msa/platform.md](../msa/platform.md) 「새 이름」).
  2. 위 보관 표 `inbox_archived_events`.
  3. D-92 「켜기 전에 갖출 것」(러닝 DB heartbeat 나이 알람 포함 — 위 D-134 항목)과 D-135(세션일 때 메인이 옛 러닝 예약을 돌리지 않기), SESSION 확정 방의 메인 '나가기' 막기 — [msa/running-session-service/migration.md](../msa/running-session-service/migration.md) M2 · M3.
  4. 손 스키마가 사본 쓰기와 맞는지 — 콤보 자연키 UNIQUE(4열)가 있어야 `ON CONFLICT`가 돈다(없으면 콤보가 모두 보관된다). 기록 · 조각 IDENTITY는 `BY DEFAULT`여야 받은 번호로 넣을 수 있다(`ALWAYS`면 모두 보관된다).
     ```sql
     SELECT pg_get_constraintdef(oid) FROM pg_constraint
     WHERE conrelid = 'running_combos'::regclass AND contype = 'u';
     SELECT table_name, identity_generation FROM information_schema.columns
     WHERE table_name IN ('running_records', 'running_segments') AND is_identity = 'YES';
     ```
  5. 설정을 켠다 — `KAFKA_CONSUMER_RUNNING_RESULT_ENABLED=true`(`kafka.consumer.running-result.enabled`). `kafka.consumer.enabled`도 켜져 있어야 뜬다.
- [ ] **메인 탈퇴 정리 완료 리스너를 켜는 배포면 순서를 지킨다** — `kafka.consumer.account-cleanup.enabled`(기본 꺼짐)를 켜기 전에 아래가 끝나 있어야 한다(D-126). `missing-topics-fatal=true`라 토픽이 없으면 앱이 뜨지 않는다. 엔진 스위치를 `SESSION`으로 바꾸기 전에 켠다 — 꺼진 채 바꾸면 탈퇴가 모두 '처리 중'에 머문다.
  1. 토픽 `{env}.account-cleanup.completed`(세션 아웃박스가 쓴다)와 권한 — 메인 계정에 그 토픽 `READ` `DESCRIBE`, 그룹 `{env}.running-service.account-cleanup` `READ`([msa/platform.md](../msa/platform.md) 「새 이름」).
  2. 보관 표 `inbox_archived_events`와 진행표 `saga_instances`(위 두 항목).
  3. 설정을 켠다 — `KAFKA_CONSUMER_ACCOUNT_CLEANUP_ENABLED=true`. `kafka.consumer.enabled`도 켜져 있어야 뜬다.
  4. Grafana에 멈춘 탈퇴 알람(`max(runiverse.user.deletion.stalled) > 0`, 5분 지속 — [metrics-convention.md](../metrics-convention.md) 「알람」, D-127)을 건다. 다시 보내기 주기 작업은 설정 없이 늘 돈다 — 처리 중인 탈퇴가 없으면 조회만 한다.
- [ ] **엔진 스위치(`running_engine_switch.engine`)를 바꾸는 작업이면 `MATCHED` · `STARTED` 방이 0개일 때만 바꾼다**(D-113 · D-135) — 메인은 방마다 엔진을 적지 않고 지금 스위치로 '세션이 맡은 방'을 판정한다. 확정된 방이 있을 때 바꾸면 그 방들의 나가기를 반대로 판정하고, 그 방을 돌릴 엔진이 없어진다. `MATCHING` 방은 남아 있어도 된다 — 마감하는 순간의 스위치로 갈린다.
  1. 모든 인스턴스가 D-135가 든 버전이다 — 그 전 버전이 `SESSION`에서 마감하면 두 엔진이 같은 방을 돈다.
  2. 아래 둘을 본다 — 방이 0, 다음 마감까지 10분 이상. 바꾼 직후 첫 SQL을 한 번 더 본다(스위치를 바꾸는 순간 마감이 겹쳤는지).
     ```sql
     SELECT status, count(*) FROM running_rooms WHERE status IN ('MATCHED', 'STARTED') GROUP BY status;
     SELECT min(execute_at) - (now() AT TIME ZONE 'Asia/Seoul') FROM scheduled_jobs
     WHERE job_type = 'MATCH_CLOSE' AND is_sent = false;
     ```
  3. D-135가 든 버전보다 앞으로 앱을 되돌리려면 스위치부터 `LEGACY`로 바꾼다.
- [ ] **뛰고 있는 방이 있는가**
  ```sql
  SELECT status, count(*) FROM running_rooms WHERE status IN ('STARTED', 'MATCHED') GROUP BY status;
  ```
  - 0이면 진행한다.
  - 0이 아니면 가능한 한 미룬다 — 러닝 트랙은 마지막 좌표부터 7시간 뒤 Redis에서 지워지고, 그 뒤 끝나는 러닝은 기록 없이 상태만 확정된다.
- [ ] **0이 아닌데 미룰 수 없으면 러닝 키의 만료를 늘린다** — 앱 서버를 **모두 내린 뒤**, 작업을 시작하기 전에. 예상 작업 시간보다 넉넉히(기본 24시간).
  ```bash
  # REDISCLI_AUTH로 비밀번호를 넘긴다 — 명령줄에 적지 않는다
  for pattern in 'running:track:*' 'running:combo:*'; do
    redis-cli --scan --pattern "$pattern" | while read -r key; do redis-cli EXPIRE "$key" 86400 > /dev/null; done
  done
  ```
  - 내리기 전에 늘리면 소용없다 — 좌표가 올 때마다, 연결이 끊길 때(`DISCONNECTED` 기록)마다 만료를 7시간으로 다시 건다. 접속을 막아도 열린 소켓과 종료 중의 끊김이 다시 건다.
  - `running:finish-lease:*`(끝내기 임대, 30초)는 늘리지 않는다 — 늘린 만큼 그 러너의 끝내기가 막힌다.
  - 백업(AOF · RDB 복사)으로 대신하지 않는다 — 만료가 시각으로 저장돼 되살려도 지난 키는 바로 지워진다.
- [ ] **Redis 서버를 바꿔 끼우는 작업이면** 뛰는 방 0일 때만 한다 — 늘린 키도 새 서버로 가지 않는다([msa/platform.md](../msa/platform.md) 「Redis」).

## 뒤

- [ ] 모든 인스턴스의 readiness가 UP이다 — `/api/v1/actuator/health/readiness`.
- [ ] 밀린 강제 종료가 돌았다 — 부팅 복구가 지난 예약을 바로 실행한다. 다음 ERROR가 있으면 그 `roomId` · `userId`를 손으로 정리한다(다음 알람이 없다).
  - `[러닝] 강제 종료 러너 처리 실패: 다시 걸기 기간 초과로 다시 하지 않음`
- [ ] 뛰는 방이 남지 않았다 — 「전」의 SQL을 다시 돌려 작업 전보다 늘어난 `STARTED`가 없는지 본다. 남아 있으면 그 방의 `RUNNING_FORCE_FINISH` 예약이 미실행(`is_sent = false`)으로 있는지 본다.
