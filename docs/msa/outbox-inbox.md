# Outbox · Inbox

서비스 사이 이벤트를 보내고 받는 코드의 규칙 — 이벤트를 새로 보내거나 받는 코드를 쓰거나 고칠 때 이 규칙을 따른다.

| 무엇 | 어디 |
|---|---|
| 테이블 스키마 (정본) | [erd.md](../erd.md) `outbox_events` · `inbox_events` |
| 이벤트 계약 (토픽·본문 필드) | [api-spec.md](../api-spec.md) 9-5 |
| 아웃박스 행이 Kafka로 나가는 경로 | [cdc.md](cdc.md) — Debezium · PostgreSQL 논리 복제 |
| 토픽·계정·권한 | [kafka.md](kafka.md) |
| 코드 위치 | [architecture.md](../architecture.md) 「패키지 구조」 — 아웃박스 · inbox는 `infrastructure/kafka/`, 리스너는 `presentation/<domain>/kafka/` |

## 왜 쓰는가

앱은 Kafka로 직접 보내지 않는다 — 이벤트는 업무 저장과 같은 트랜잭션에서 `outbox_events`에 쓰고, 커밋된 행은 CDC가 Kafka로 옮긴다(D-06, [cdc.md](cdc.md)). 전달은 최소 한 번이라 받는 쪽은 inbox로 두 번 처리하지 않는다(「받는 쪽 — Inbox」).

## 흐름

```text
[running-service]                                     [AI 서버]
 9-2 확정 트랜잭션
   ├ record_cards · record_card_images INSERT
   └ outbox_events INSERT ──┐  (함께 커밋)
                            │
                   WAL → Debezium (cdc.md)
                            │
                            ▼
              {env}.record-card.music.requested ──▶ inbox로 중복 거름 → 음악 생성
                                                              │
 inbox로 중복 거름 → 음악 상태 변경  ◀── {env}.record-card.music.generated
 (완료 구독 — RecordCardMusicGeneratedListener)
```

## 보내는 쪽 — 아웃박스

### 언제 쓰는가

- **이벤트를 만든 저장과 같은 트랜잭션에서 쓴다** — 포트는 `@Transactional` 메서드 안에서 부른다. S3 확인처럼 트랜잭션 밖에서 도는 단계에서 부르지 않는다. 지금은 `RecordCardDraftSaver.save()`(작성 확정)·`RecordCardEditor.apply()`(수정)·`RetryRecordCardMusicHandler.handle()`(다시 만들기), 방 확정의 `RoomConfirmedPublisher`, 사용자 변경의 `ChangeNicknameHandler`·`ChangeProfileImageHandler`·`DeleteProfileImageHandler`·`AccountRemover`, 탈퇴 정리 요청의 `AccountDeletionRequester`·`AccountCleanupResender`다.
- **실제로 새로 저장했을 때만 쓴다** — 재시도·이미 처리된 요청·409로 끝나는 경로는 쓰지 않는다. 9-2는 카드 저장 결과가 `CREATED`일 때만 부르고, 확정된 초안을 다시 부른 재시도는 저장 전에 돌아가 이벤트를 다시 쓰지 않는다. 수정은 음악 재료가 바뀌었을 때만, 다시 만들기는 `FAILED`인 음악이 있을 때만 쓴다.
  - 이 규칙이 앱 쪽 중복을 막는다. 이벤트 ID는 막지 못한다 — 다시 쓰면 새 ID를 가진 다른 이벤트가 된다.
- **앱은 Kafka로 직접 보내지 않는다** — 커밋 뒤 직접 발행도, 아웃박스와 직접 발행을 함께 쓰는 것도 하지 않는다. running-service에는 Kafka 프로듀서가 없다.

### 어떻게 쓰는가

- **애플리케이션은 아웃박스를 모른다** — 포트는 업무 언어로 짓는다(`RequestRecordCardMusicPort.request()` — "음악을 요청한다"). 아웃박스 행으로 바꾸는 것은 `infrastructure/kafka/outbox/`의 어댑터다.
- **이벤트 ID는 어댑터가 UUIDv7로 정한다** — DB가 매기지 않는다. Kafka 헤더 `id`로 나가 받는 쪽이 중복을 거르는 키가 된다. CDC가 같은 행을 다시 보내도 ID는 같다.
- **`aggregate_type` · `aggregate_id`는 이벤트의 대상이다** — `aggregate_id`가 Kafka key가 되어, 같은 대상(카드)의 이벤트는 같은 파티션으로 가고 순서가 지켜진다.
- **토픽 이름은 `KafkaNamingProperties.topic(name)`으로 만든다** — 환경 접두어(`dev`·`test`·`prod`)를 문자열로 직접 붙이지 않는다. 어댑터에는 접두어 없는 이름만 상수로 둔다(`record-card.music.requested`).
- **본문(payload)은 계약대로 직접 조립한다** — 도메인 객체나 DTO를 통째로 직렬화하지 않는다. 필드 이름이 코드 리네임에 따라 바뀌면 받는 쪽이 깨진다.
  - 키 이름은 계약이 정한 형식이다(요청 이벤트는 받는 쪽에 맞춘 `snake_case`).
  - **값이 없어도 키를 빼지 않고 `null`로 둔다** — `LinkedHashMap`을 쓴다(`Map.of`는 null을 받지 않는다).
  - 시각처럼 형식이 갈리는 값은 어댑터에서 형식을 정해 문자열로 넣는다(요청 이벤트의 `start_at`은 `+09:00`, 초까지).
- **행은 한 번 쓰고 고치지 않는다** — 앱은 이 테이블을 조회·수정·삭제하지 않는다. 발행 상태 컬럼도 없다(어디까지 발행됐는지는 복제 슬롯으로 본다 — [cdc.md](cdc.md)).

### 테이블

정본은 [erd.md](../erd.md) `outbox_events`다. 코드를 쓸 때 알아야 할 것만 옮긴다.

- 이벤트 종류마다 테이블을 나누지 않는다 — 한 테이블에 `aggregate_type`·`topic`으로 구분한다.
- **`topic`·`aggregate_type`은 CHECK로 허용 값을 막는다** — 이벤트를 늘리면 식을 넓혀야 저장된다. 엔티티는 세 환경 토픽을 모두 허용하고, **배포 DB(test·prod)는 그 환경 토픽만** 허용한다 — 손으로 만든 DDL이라 이벤트를 늘릴 때 함께 넓힌다.
- FK·인덱스를 두지 않는다. 행은 지우지 않고 남긴다(보관 기간은 아직 정하지 않았다).

## 받는 쪽 — Inbox

> running-service가 완료 토픽(`{env}.record-card.music.generated`)을 받을 때 쓴다. 이벤트 모양과 경우별 처리는 api-spec 9-5가 정본이다. 코드는 「지금 있는 이벤트」 표.

AI 서버로 가는 요청 이벤트의 inbox는 **AI 서버가 맡는다.** running-service는 거를 키(헤더 `id`)를 실어 보낼 뿐이다.

### 정해진 것

- **같은 이벤트가 다시 온다고 전제한다** — CDC 재시작, 컨슈머 리밸런스, 오프셋 커밋 전 장애 모두 같은 이벤트를 다시 준다.
  - 프로듀서 중복 방지(`enable.idempotence`)를 켜도 마찬가지다([kafka.md](kafka.md) 「보내는 쪽은 중복 방지를 켠다」).
- **running-service 전체가 컨슈머 그룹 하나로 받는다** — ALB 뒤 인스턴스가 여럿이어도 이벤트 하나는 한 인스턴스만 처리한다. 처리 결과는 DB에만 쓰고 인스턴스 메모리에 두지 않는다 — 어느 인스턴스가 받아도 같다.
- **처리하지 못하면 오프셋을 커밋하지 않는다** — 다시 받아 처리한다.
- **inbox와 상태 규칙은 둘 다 둔다** — 막는 것이 다르다.

  | | 막는 것 | 예 |
  |---|---|---|
  | inbox | 같은 **이벤트**를 두 번 처리하는 것 | 같은 완료 이벤트가 두 번 왔다 |
  | 상태 규칙 (사진 음악은 `GENERATING`인 행만, 기본곡은 끝난 곡도 결과대로 바꾼다) | 같은 **음악**의 상태가 두 번 바뀌는 것 | 다른 이벤트가 이미 끝난 음악을 다시 가리킨다 — 기본곡은 수정 요청의 결과라 성공·실패 모두 받는다(api-spec 9-3) |

- **대상 행이 없으면 그 결과만 건너뛰고 로그를 남긴다** — 이미 지운 카드·수정에서 뺀 사진의 늦은 완료다. 오류로 보고 재시도하지 않는다.

- **이벤트 키는 헤더 `id`다** — 보내는 쪽이 이벤트마다 정하고, 같은 이벤트를 다시 보내도 같은 값을 쓴다. 완료 이벤트는 AI 서버가 `inference_id`(요청마다 새로 생기는 AI 서버 쪽 고유값)를 넣는다. **헤더 `id`가 없는 이벤트는 받지 않는다** — 중복을 거를 키가 없어 계약 위반으로 보고 건너뛴다(ERROR).
  - **같은 키면 같은 내용이어야 한다** — inbox는 키만 보고 본문을 비교하지 않는다. 같은 키로 다른 결과가 오면 두 번째는 버려진다. 그래서 AI 서버는 재시도를 안에서 끝내고 최종 결과만 한 번 보낸다.
- **결과에 있는 대상만 바꾼다** — 결과에 없는 대상은 다른 요청의 것일 수 있어 건드리지 않는다. 요청이 겹쳐도(생성 중에 수정·다시 만들기) 각 결과가 자기 요청의 대상만 바꾼다.

### 처리 순서

1. 트랜잭션을 연다.
2. inbox에 이벤트 키를 INSERT한다 — `(topic, event_id)`가 PK라 이미 있으면 충돌한다. **충돌하면 처리된 이벤트다** — 아무것도 바꾸지 않고 커밋한다.
3. 대상의 상위 행을 잠근다 — 기록 카드는 기록 행 `FOR UPDATE`(모든 쓰기와 같은 잠금 규칙).
4. 결과마다 대상 행을 찾아 상태를 바꾼다(상태 규칙을 따른다).
5. 커밋한다 — inbox 기록과 상태 변경이 함께 커밋되거나 함께 롤백된다.
6. 커밋한 뒤 오프셋을 커밋한다 — 5와 6 사이에 죽으면 다시 받지만 2에서 걸러진다.

### 처리할 수 없는 메시지

| 경우 | 처리 | 로그 |
|---|---|---|
| 잠깐 생긴 DB 문제 — 연결 끊김·커넥션 풀 대기 초과·잠금 대기 초과·데드락 | 오프셋을 커밋하지 않고 다시 받는다 — DB가 돌아오거나 잠금이 풀리면 처리된다. 1초부터 두 배씩 최대 60초 간격, 횟수 제한 없이(완료 결과를 버리지 않는다). 그동안 그 파티션은 기다린다 — DB가 안 되면 뒤 메시지도 처리할 수 없다 | ERROR |
| 헤더 `id` 없음·본문을 읽지 못함·필수 필드 없음·모르는 값(계약 위반) | 건너뛰고 오프셋을 커밋한다. 리스너가 usecase를 부르기 전에 거른다 | ERROR |
| **그 밖의 모든 예외** — 업무 예외, 값 문제로 DB가 거부(NUL 문자·길이 초과·제약 위반), 예상하지 못한 예외(NPE 등) | 다시 받지 않고 건너뛴다 — 다시 받아도 같아서, 파티션이 하나라 멈추면 뒤 이벤트가 모두 밀린다 | ERROR |

- **다시 받을지는 원인 예외의 SQLState로 가른다** — 같은 DB 끊김도 나는 자리(트랜잭션 시작·쿼리·커밋)마다 감싸는 예외 타입이 달라 타입으로는 빠짐없이 고를 수 없다. 원인 체인에서 `SQLException`을 찾아 `08`(연결)·`40`(데드락·직렬화)·`57`(DB 재시작·관리자 종료·문장 취소)·`55P03`(잠금 대기 초과)이면 다시 받는다. SQLState 없이 오는 커넥션 풀 대기 초과는 `SQLTransientException`·`SQLRecoverableException` 타입으로 본다(`KafkaConsumerConfig`).
- **넘긴 메시지는 되살릴 수 있다** — 로그에 토픽·파티션·오프셋·key가 남고, 메시지는 토픽에 7일 남는다. inbox에 기록되지 않아 다시 넣으면 처리된다.
- **약점** — 우리 코드 버그로 실패해도 넘어간다. ERROR 로그(`[공통] Kafka 메시지 처리 건너뜀`)로 드러나고, 건너뜀 알람은 러닝 결과 이벤트를 받기 전에 만든다(D-51, 아래 「정하지 않은 것」 2).
- 계약 위반은 inbox에 넣지 않는다 — 처리하지 않은 메시지다. 원문은 로그로 찾는다(본문 전체가 아니라 토픽·파티션·오프셋·key).
- **세션 inbox는 방 확정 · 탈퇴 정리 요청을 건너뛰지 않는다** — `정함 (12-02, D-105)`. 이 둘은 다시 오지 않는 사실이다 — 방 확정 하나가 빠지면 그 방은 세션에 없어 대기 · 예약 · 결과가 모두 없고 메인 자리도 풀리지 않는다. 그래서 위 표의 두 줄(계약 위반 · 그 밖의 예외)이 세션 방 확정에서는 이렇게 바뀐다.

  | 경우 | 세션 방 확정 (`{env}.running-room.confirmed`) | 세션 사용자 변경 (`{env}.user.changed`) |
  |---|---|---|
  | 잠깐 생긴 DB 문제 | 위와 같다 — 다시 받는다 | 위와 같다 |
  | 계약 위반 | 리스너가 예외로 올린다(`RoomConfirmedMessageMapper`) → 보관 표에 남기고 넘긴다 | 건너뛴다(ERROR) — 다음 방 확정이 새 값을 싣는다(D-97) |
  | 그 밖의 예외(도메인 규칙 위반 포함) | 보관 표에 남기고 넘긴다 | 건너뛴다(ERROR) |

  - 보관 표는 러닝 DB `inbox_archived_events`([erd.md](../erd.md) 「7. 러닝 DB」) — 메시지 위치(토픽 · 파티션 · 오프셋)가 PK라 헤더 `id`가 없는 메시지도 남는다. Kafka 오류 처리기(`KafkaConsumerConfig`)가 넘기기 직전에 새 트랜잭션으로 쓴다. 로그는 `[공통] Kafka 메시지 보관 후 건너뜀`.
  - **보관이 실패하면 넘기지 않는다** — 같은 메시지를 다시 받는다. DB가 끊긴 동안은 한 바퀴가 커넥션 대기(5초)만큼 걸린다.
  - 보관 행이 하나라도 생기면 즉시 알람이다(D-101, [metrics-convention.md](../metrics-convention.md) 「알람」). 탈퇴 정리 요청은 받는 길을 만들 때 같은 표에 남긴다.
- **메인 결과 받기(`{env}.running-room.result`)도 건너뛰지 않는다** — `정함 (12-08, D-110)`. 결과 하나가 빠지면 그 참가자의 기록 · 자리 · 쿨다운이 메인에 없다. 세션 방 확정과 같은 규칙으로, 메인 DB에 같은 모양의 보관 표 `inbox_archived_events`([erd.md](../erd.md))를 두고 계약 위반 · 그 밖의 예외를 남긴 뒤 넘긴다. 무엇을 넘기는지는 [api-spec.md](../api-spec.md) 14-3 · 14-4와 D-111. 음악 완료 토픽은 지금처럼 건너뛴다.
  - Redis 연결 끊김 · 타임아웃 · LOADING · BUSY(쿨다운 걸기)도 잠깐 생긴 문제로 보고 다시 받는다 — 쿨다운을 자리 풀기 전 같은 트랜잭션에서 걸기 때문이다. 그 밖의 Redis 오류(스크립트 오류 등)는 보관한다(D-111 · D-112).
  - inbox에는 결과 본문 전체가 아니라 요약을 남긴다 — 구간 배열 때문에 한 건이 1 MB에 닿을 수 있다(erd `inbox_events`).
  - 리스너는 전용 설정 `kafka.consumer.running-result.enabled`(기본 꺼짐)와 `kafka.consumer.enabled`가 모두 켜져야 뜬다 — 토픽 · 권한과 D-92 「켜기 전에 갖출 것」이 갖춰지기 전에는 켜지 않는다([../operations/maintenance-checklist.md](../operations/maintenance-checklist.md)).

### 테이블

`inbox_events` — [erd.md](../erd.md) `inbox_events`.

- **받은 본문을 그대로 남긴다** — 무엇을 받았는지 DB에서 본다(아웃박스가 보낸 것을 남기는 것과 짝이다). AI 서버 쪽 기록과 맞춰 볼 때 쓴다.
- **행은 남긴다** — 보관 기간과 정리는 아웃박스와 함께 정한다.
- **배포 DB** — prod는 손으로 만든 DDL과 앱 계정 권한(`INSERT`·`SELECT`), test는 앱이 기동할 때 만든다(`ddl-auto=update`, 앱 계정이 만들어 권한을 따로 주지 않는다).

### 검증 — 테스트가 못 보는 것

E2E는 compose의 평문 Kafka · Debezium으로 메인 · 세션 리스너를 켜 러닝 세션 이벤트(방 확정 · 사용자 변경 · 결과 · 탈퇴 정리)를 실제로 주고받는다. 음악 완료는 AI 서버가 없어 E2E가 보지 않는다. SASL · 배포 클러스터처럼 새 환경에 붙이거나 설정을 바꾸면 직접 확인한다. 로컬 앱으로 붙는 방법은 [kafka.md](kafka.md) 「로컬 앱으로 붙기」.

| 확인 | 로컬 앱 → 개발 클러스터 | test | prod |
|---|---|---|---|
| 접속 — TLS·SCRAM, 그룹 가입, 파티션 배정 | ✅ | ✅ 배포된 앱 | ✅ 배포된 앱 |
| 성공 이벤트 → 기본곡·사진 음악 `COMPLETED` + key, inbox 행 1줄, 컨슈머 지연 0 | ✅ | | |
| 같은 이벤트를 다시 보냄 → inbox에서 걸러 UPDATE 없음 | ✅ | | |
| 헤더 `id` 없는 이벤트 → ERROR를 남기고 건너뜀 | ✅ | | |
| 이미 끝난 **사진** 음악에 늦은 `FAILED` → 덮어쓰지 않음 (기본곡은 11-23부터 결과대로 바꾼다) | ✅ | | |
| `GENERATING`인 음악에 `FAILED` → `FAILED` | ✅ | | |
| 앱 서버 → 브로커 `9092` (보안 그룹) | — | ✅ | ✅ |
| 앱 서버가 접속 값·CA 인증서 파라미터를 읽고 복호화한다 (IAM·KMS) | — | ✅ | ✅ |
| 토픽 `READ` `DESCRIBE`·그룹 `READ` 권한 | ✅ | ✅ 파티션 배정 | ✅ |
| `inbox_events`와 앱 계정 권한 | ✅ | ✅ 기동할 때 생성 | ✅ |
| CA 인증서가 컨테이너에 읽기 전용으로 마운트된다 | — | ✅ 배포 워크플로 | ✅ 시작 템플릿 버전 8 — 배포로 뜬 새 인스턴스 |
| AI 서버가 보낸 완료 이벤트(헤더 `id` = `inference_id`)가 반영된다 | — | AI 서버 반영 뒤 | AI 서버 반영 뒤 |

- **11-23 실제 왕복(로컬 앱 → test DB·test 토픽)** — 9-2 → 아웃박스 → Debezium → AI 서버 수신까지 됐다(AI가 카드 ID·사진 ID를 그대로 돌려보냈다). AI의 완료 이벤트는 헤더 이름이 `id`가 아니라 `inference_id`여서 받는 쪽이 '헤더 `id` 없음'으로 건너뛰는 상태이고, AI 음악 엔드포인트가 없어 결과도 `FAILED`(`INVOKE`)였다. AI 쪽이 두 가지를 고치면([ai-server/README.md](ai-server/README.md) 「기다리는 것」 1–2) 위 표 마지막 줄을 같은 방법으로 확인한다.
- 로컬 검증에 쓴 메시지는 확인 뒤 `kafka-delete-records`로 지웠다([kafka.md](kafka.md) 「지금 설정 때문에 지켜야 할 것」).

### 정하지 않은 것

1. ~~처리하지 못한 메시지를 따로 모을지(DLT)~~ — **세션 받는 쪽은 정했다 → D-105** (러닝 DB 보관 표 `inbox_archived_events`, 위 「처리할 수 없는 메시지」). 메인이 받는 결과도 정했다 → D-110 (메인 DB 같은 모양 보관 표). **정했다 → D-51** ([decisions.md](decisions.md) — 러닝 결과 이벤트를 받기 전에 만든다): 처리하지 못한 메시지를 따로 모은다. DLT 토픽으로 정하면 앱이 DLT에 쓰는 것이 「보내는 쪽 — 아웃박스」 '앱은 Kafka로 직접 보내지 않는다'의 하나뿐인 예외가 된다(보관 테이블이면 예외가 없다). 보관 테이블로 정했다(D-105 · D-110) — DLT 토픽은 쓰지 않는다. 음악 완료 토픽은 위 「처리할 수 없는 메시지」대로 건너뛴다.
2. ~~계약 위반·건너뜀 알람~~ — **정했다 → D-51 · 만들었다 → D-114 (12-08)**: 건너뛰거나 따로 모은 메시지를 메트릭으로 세어 알람을 건다([metrics-convention.md](../metrics-convention.md) `runiverse.kafka.messages` · 「알람」 — 메인 · 세션 모두). 러닝 DB와 메인 사본의 대조는 M3로 옮겼다([running-session-service/consistency.md](running-session-service/consistency.md) 「대조」).
3. **inbox 행 보관 기간·지난 행 정리** — 아웃박스와 함께 정한다.

## 지금 있는 이벤트

| 토픽 (`{env}.` 생략) | 방향 | 쓰는 곳 | 코드 | 받는 쪽 중복 거르기 |
|---|---|---|---|---|
| `record-card.music.requested` | running-service → AI | 9-2 작성 확정, 9-3 수정(바로 반영·9-2 수정 확정), 9-6 다시 만들기 | `RecordCardDraftSaver`·`RecordCardEditor`·`RetryRecordCardMusicHandler` → `RequestRecordCardMusicPort` → `RecordCardMusicOutboxAdapter` | AI 서버 inbox — 헤더 `id` — 제안 (D-09), AI 서버와 확인 전 |
| `record-card.music.generated` | AI → running-service | AI 서버가 음악을 만든 뒤 | `RecordCardMusicGeneratedListener` → `RecordCardMusicGeneratedMessageMapper`(검사·Command 변환) → `CompleteRecordCardMusicUsecase` → `CompleteRecordCardMusicHandler`(`RecordInboxEventPort` → `InboxEventAdapter`) | running-service inbox — 헤더 `id`(= `inference_id`) + 상태 규칙 |
| `running-room.confirmed` | running-service → running-session-service | 모집 마감 · 혼자 달리기 생성 — `RoomConfirmedPublisher` → `RoomConfirmedOutboxAdapter` (api-spec 14-1) | `RoomConfirmedListener` → `RoomConfirmedMessageMapper` → `ConfirmRunningRoomUsecase` → `ConfirmRunningRoomHandler`(inbox → `RunningRoom.confirm` → 없을 때만 넣기 → 예약) | 세션 inbox — 헤더 `id` + 방 번호 '없을 때만 넣기'. 처리 못 하면 보관(D-105) |
| `running-room.result` | running-session-service → running-service | 참가자 끝 · 방 닫힘 — 세션 `ParticipantResultOutboxAdapter` · `RoomCombosOutboxAdapter` (api-spec 14-3 · 14-4) | `RunningRoomResultListener` → `RunningRoomResultMessageMapper` → `ApplyParticipantResultUsecase` · `ApplyRoomCombosUsecase` | 메인 inbox — 헤더 `id`. 처리 못 하면 보관(D-110) |
| `account-cleanup.requested` | running-service → running-session-service | 탈퇴 접수 · 다시 보내기 — `AccountDeletionRequester` · `AccountCleanupResender` → `AccountCleanupRequestedOutboxAdapter` (api-spec 14-5) | 세션 `AccountCleanupRequestedListener` → `AccountCleanupRequestedMessageMapper` → `CleanUpAccountUsecase` | 세션 inbox — 헤더 `id`. 처리 못 하면 보관 |
| `account-cleanup.completed` | running-session-service → running-service | 정리 끝 — 세션 `AccountCleanupCompletedOutboxAdapter` (api-spec 14-6) | `AccountCleanupCompletedListener` → `AccountCleanupCompletedMessageMapper` → `CompleteAccountDeletionUsecase` | 메인 inbox — 헤더 `id`. 처리 못 하면 보관(D-126) |
| `user.changed` | running-service → running-session-service | 닉네임 · 프로필 사진 변경, 탈퇴 끝 — `ChangeNicknameHandler` 등 → `UserChangedOutboxAdapter` (api-spec 14-2) | `UserChangedListener` → `UserChangedMessageMapper` → `ChangePlayerProfileUsecase` → `ChangePlayerProfileHandler`(inbox → 진행 중 참가의 프로필 사본) | 세션 inbox — 헤더 `id`. 처리 못 하면 건너뜀 |

## 로컬 가짜 AI (음악 완료)

로컬은 Debezium·Kafka·AI 서버가 없어 음악이 계속 `GENERATING`이다. 그 자리만 가짜로 바꾼다 — 포트·usecase·Handler·도메인은 그대로다.

```text
9-2 → LocalAiMusicAdapter(@Primary) ─┬→ RecordCardMusicOutboxAdapter (outbox는 운영과 같이 쓴다)
                                      └→ 커밋 뒤 5초 → 성공 완료 메시지(9-5 형식 ConsumerRecord)를 Spring 이벤트로 발행
                                           → LocalRecordCardMusicGeneratedListener → Mapper → usecase(inbox·음악 저장)
```

- **켜지는 조건 — 네 가지가 모두 맞을 때만 두 빈이 생긴다**: `local` 프로필 · `KAFKA_CONSUMER_ENABLED=false` · `KAFKA_ENV=dev` · `RECORD_CARD_MUSIC_LOCAL_AI_ENABLED`(기본 `true`, 빈 값은 꺼짐). test·deploy는 앞의 두 조건에서 막힌다 — 프로필을 잘못 넣어도 구독이 켜진 서버는 만들지 않는다. 로컬 앱을 test DB에 붙이면(`KAFKA_ENV=test`, [cdc.md](cdc.md)) 꺼져, 가짜 결과로 test DB 카드를 완료하지 않는다. E2E도 `KAFKA_ENV=test`라 꺼지고, 카드 생성 직후 `GENERATING`을 확인하므로 `.env.test`에서 `false`로도 끈다.
- **음악 key**: 기본곡·사진곡 모두 `RECORD_CARD_MUSIC_LOCAL_AI_MUSIC_KEY` 하나(로컬 버킷에 올려 둔 파일)를 쓴다. 서버는 AI가 준 key를 그대로 저장·조회하므로 key 규칙을 흉내 내지 않는다. 켜졌는데 비어 있으면 기동하지 않는다.
- **결과는 성공만 보낸다.** 실패·늦은 결과·중복은 운영 리스너 단위 테스트가 본다.
- **예약은 인스턴스 메모리에만 있다** — 5초 안에 서버를 끄면 그 카드는 `GENERATING`으로 남는다. 로컬 전용이라 다시 보내지 않는다.
- **테스트**: `LocalAiMusicAdapterTest`(위임·커밋 뒤 예약·메시지 형식이 운영 Mapper를 통과), `LocalAiMusicWiringTest`(조건별 빈 생성·`@Primary`·요청 → 수신기 → usecase 실제 연결).

## 새 이벤트를 더할 때

**보내는 쪽**

- [ ] api-spec에 계약을 적는다 — 토픽, 방향, 단위, key, 본문 필드
- [ ] 업무 언어로 포트를 만들고, `infrastructure/kafka/outbox/`에 어댑터를 둔다
- [ ] 포트를 부르는 곳이 저장과 같은 트랜잭션이고, 새로 저장했을 때만 부르는지 확인한다
- [ ] erd `outbox_events`의 CHECK를 넓힌다 — `ck_outbox_event_topic`, 새 대상이면 `ck_outbox_event_aggregate_type`과 `AggregateType`. **test·prod DB의 CHECK도 손으로 함께**(각 환경 토픽만)
- [ ] Kafka에 토픽을 만들고 권한을 준다 ([kafka.md](kafka.md))
- [ ] CDC 설정이 바뀌는지 확인한다 ([cdc.md](cdc.md))
- [ ] 테스트 — 아래 「테스트」의 세 층

**받는 쪽**

- [ ] 받는 서비스의 inbox로 거를 키를 정해 계약에 적는다
- [ ] 컨슈머 그룹과 읽기 권한을 정한다 ([kafka.md](kafka.md))

## 테스트

| 층 | 무엇을 보는가 | 예 |
|---|---|---|
| 단위 | 어댑터가 계약대로 행을 만드는가 — 토픽(접두어), key, 본문 키 이름·null·시각 형식 | `RecordCardMusicOutboxAdapterTest` |
| 단위 | 새로 저장했을 때만 포트를 부르는가 — 재시도·409·실패 경로에서는 부르지 않는다 | `RecordCardDraftSaverTest` |
| 통합 | 흐름 안에서 요청이 남는가 — 포트를 메모리 대역으로 바꾼다 | `InMemoryRecordCardMusicRequests` |
| E2E | 실제 DB에 행이 남는가 — 실패한 요청은 0줄, 성공한 요청은 1줄 | `RecordCardE2eTest` |
| 단위 (받는 쪽) | 계약 위반을 usecase 전에 거르는가 — 헤더 `id`·본문·key·status·음악 목록·성공인데 key 없음 | `RecordCardMusicGeneratedListenerTest` |
| 단위 (받는 쪽) | 중복은 아무것도 바꾸지 않는가, 결과에 있고 `GENERATING`인 음악만 바꾸는가 | `CompleteRecordCardMusicHandlerTest` · `RecordCardMusicUpdateTest` |
| 단위 (받는 쪽) | 처음이면 1줄, 다시 오면 0줄로 판정하는가 / 접속 값이 없으면 기동을 막고, 잠깐 생긴 DB 문제(감싼 모양과 상관없이 SQLState로)만 다시 받고 나머지는 건너뛰는가 | `InboxEventAdapterTest` · `KafkaConsumerConfigTest` |

- **테스트가 통과해도 검증되지 않는 것** — CDC가 실제로 발행하는지, 헤더·key·토픽이 컬럼대로 나가는지, 배포 DB의 CHECK, 리스너가 실제 브로커에서 받는지와 `ON CONFLICT` SQL — 러닝 세션 이벤트는 E2E가 compose의 Kafka · Debezium으로 보고, 음악 요청 · 완료와 배포 환경은 직접 확인한다. 직접 확인하는 항목은 [cdc.md](cdc.md) 「검증 — 테스트가 못 보는 것」(보내는 쪽)과 위 「받는 쪽 — Inbox」 「검증 — 테스트가 못 보는 것」.
