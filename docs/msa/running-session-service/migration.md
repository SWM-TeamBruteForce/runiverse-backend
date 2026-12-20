# 러닝 세션 서버 — 옮기기

러닝 세션을 메인 서버(running-service)에서 떼어 내는 순서다. 기존 코드를 지우지 않고 옆에 새로 만들어 검증하고, 별도 저장소로 옮긴 뒤 옛 코드를 지운다. 지금 코드가 어디서 얽혀 있는지, 무엇을 먼저 고치는지, 단계마다 무엇을 하고 무엇이 통과해야 다음으로 가는지, 어떻게 되돌리는지, 언제 지우는지를 적는다.

| 무엇 | 어디 |
|---|---|
| 단계 진행 상태 | [README.md](README.md) 「진행 단계」 |
| 목표 구조 — 경계 · 데이터 주인 · 넘기기 · 이벤트 · 공개 경로 | [architecture.md](architecture.md) |
| 불변식 · 탈퇴 saga · 대조 | [consistency.md](consistency.md) |
| 세션 안 동작 — 끝내기 · 계획 종료 | [runtime.md](runtime.md) |
| 비교군 · 시나리오 · 판정 | [verification.md](verification.md) |
| 기준 숫자 (`K-…`) | [load_test/msa/PREREG.md](../../../load_test/msa/PREREG.md) |
| EKS 단계 · 파드 종료 값 | [../eks.md](../eks.md) 「도입 단계 E0–E7」 「계획 종료」 |
| 결정과 바뀐 이력 | [../decisions.md](../decisions.md) |
| 레이어 · 패키지 · 다중 인스턴스 | 레이어 규칙 ([docs/architecture.md](../../architecture.md)) |

> 상태: 계획 — 단계 상태는 [README.md](README.md) 「진행 단계」에만 둔다. 절마다 `운영 중` · `정함 (D-xx)` · `제안` · `정하지 않음`을 단다. 「지금 얽힌 곳 (11-24 기준)」과 표의 '지금' · '지금 코드' 칸만 지금 코드다.

> 주소·키·비밀값은 적지 않는다 — Parameter Store 이름까지만.

- **`- [ ]`는 할 일 단위다** — 그 일을 끝낸 PR이 체크한다. 상자가 다 차도 단계는 README 「진행 단계」에서 닫는다.
- **나가는 조건의 숫자는 PREREG에만 둔다** — 여기서는 `K-SCn-*` id로 가리킨다. 0이어야 하는 불변식(I1 · I5)과 기간(주 · 슬롯 저녁 수)은 여기 적는다.
- **나가는 조건 · 지울 기준을 바꾸려면 결정부터** — [../decisions.md](../decisions.md)에 항목을 먼저 쓰고 같은 PR에서 이 문서를 고친다.
- **이 문서는 메인 저장소에 남는다** — 옛 코드는 메인 저장소에서 지운다. M8 뒤에는 옮긴 기록으로 남는다.

## 방식

`정함 (D-22, D-47, D-62, D-78)` — 지금 코드는 지우지 않고, 같은 저장소에 별도 앱을 새로 만들어 compose와 test에서 검증한 뒤 별도 저장소로 옮기고 운영을 전환한다. 단계는 「단계 M0–M9」.

- **지우지 않고 옆에 새로 만든다** — 지금 러닝 세션 코드(이하 옛 엔진)는 M7까지 운영을 맡고 M8에 지운다.
- **처음부터 따로 띄운다** — 새 코드는 루트의 `running-session-service/`에 별도 Spring Boot 앱으로 만든다. 모놀리스 안에서 호스팅하지 않는다(D-78).
- **애그리거트를 쪼개지 않고 새로 만든다** — 매칭과 러닝은 한 애그리거트다(「지금 얽힌 곳 (11-24 기준)」). 메인 쪽은 넘기기 이벤트를 쓰고 결과를 받는 일만 더한다.
- **선행 수정은 모놀리스에 먼저** — 「선행 수정 F1–F9」. 새 엔진의 끝내기도 같은 구조다(D-63, D-82).

## 지금 얽힌 곳 (11-24 기준)

`운영 중` — 11-24 코드를 센 것이다. import · 끝내기 안 정책 · Redis 리스너 행은 M0 선행 수정(F1 · F3 · F7, 11-25) 뒤의 코드다. 목표 쪽 결론은 [architecture.md](architecture.md) 「경계 — 생애 단계」.

**러닝과 매칭이 한 애그리거트다**

| 얽힌 곳 | 지금 코드 | 옮길 때 |
|---|---|---|
| 애그리거트 | `RunningRoom`이 모집(`join` · `leave` · `invite` · `acceptInvitation` · `closeMatching`)과 러닝(`start` · `rejoin` · `finishSession` · `finish` · `cancel`)을 함께 들고 `RoomSession` · `RoomInvitation`을 품는다 | 새 엔진은 자기 러닝 세션 모델을 갖는다. 옛 클래스는 M8에서 러닝 메서드만 줄인다 |
| 어댑터 | `RunningPersistenceAdapter`가 러닝 포트 13개 + 매칭 포트 9개 + `LoadUserStatusPort`를 구현한다 — 주석 '매칭 유스케이스가 자기 포트로 같은 애그리거트를 다룬다' | M8에서 러닝 포트를 뺀다 |
| 잠금 | 참가자 → 방 순서(레이어 규칙). 시작 · 취소 · 끝내기 · 강제 종료 · 탈퇴 정산이 같은 행을 잠그고, 방 행은 매칭 배정 · 초대 · 모집 마감 · 채팅도 잠근다. 매칭과 러닝 사이에 선을 그으면 같은 방 · 참가자 행을 쓰는 트랜잭션이 매칭 10개 + 러닝 7개다 | 생애 단계로 나눠 단계마다 쓰는 쪽이 하나다 (D-26) |
| import | `application/match` → `domain.running` 38파일, `application/running` → `application/match` 5파일(예: `SettleRunningForAccountDeletionHandler` · `ForceFinishSteps`), 반대 7파일(예: `SendInvitationHandler`). running → recordcard 2, recordcard → running 1, user → running 1 | 새 엔진은 메인을 import하지 않는다(「경계 검사」) |
| 공유 VO · 포트 | `Pace` · `AvgPace` · `RunningRoomId` · `RunningRecordId`. `UserPersistenceAdapter`(포트 약 30개)가 끝내기에 `LoadUserWeightPort` · `UpdateUserAvgPacePort`를 준다 | 몸무게는 넘기기 스냅샷, 평균 페이스는 메인 inbox (architecture 「데이터 주인」) |
| 끝내기 안 정책 | `RunningFinishSteps`가 판정 트랜잭션에서 몸무게(`LoadUserWeightPort`)를 읽고, 확정 트랜잭션에서 페널티 · 쿨다운(`StartMatchCooldownPort`) · 평균 페이스(`UpdateUserAvgPacePort`)를 한다. 날씨(`LoadWeatherPort`)는 `RunningFinisher`의 봉인(잠금 밖)이다 | 「선행 조건」 — 정책을 끝내기 밖 반응으로 뺀다 |
| 오류 코드 | application `ErrorCode`가 sealed(`permits` 11개)이고 `GlobalExceptionHandler.toStatus()`가 빠짐없이 가른다. 다른 Gradle 프로젝트는 끼지 못해 그 예외가 일반 처리기로 떨어져 500이 되고 `ErrorExposurePolicy`가 가린다. `RunningWebSocketHandler`가 `BusinessException` · `ErrorCode`를 import한다 | 모듈 자기 오류 코드 + WS 오류 변환기(「원격처럼」) |
| Redis 리스너 | `RunningChannelConfig`의 컨테이너 둘 — `runningChannelContainer`(`@Primary`, 실행기 지정 없음)를 `MatchChannelConfig` · `NotificationChannelConfig` · `ScheduleChannelConfig` · `MatchRoomSubscriber`가, `runningRoomChannelContainer`(`running:room:*`, 상한 있는 실행기 두 줄 — F7 · D-87)를 `RunningRoomSubscriber`가 쓴다 | 세션 앱은 자기 리스너 컨테이너를 갖는다(「원격처럼」) |
| 예약 작업 | `scheduled_jobs` 한 테이블, 채널 `schedule:job` 하나. 실행기는 매칭 셋(`MATCH_CLOSE` · `RUNNING_READY` · `RUNNING_REMINDER`)과 러닝 둘(`RUNNING_START` · `RUNNING_FORCE_FINISH`). `RunScheduledJobHandler.executorOf`는 실행기 없는 종류에 `IllegalStateException`을 던진다 | 서비스마다 자기 테이블 · 채널 (D-29) |
| 쿨다운 | `MatchCooldownRedisAdapter`가 매칭 `MatchCooldownPort`와 러닝 `StartMatchCooldownPort`를 함께 구현한다(키 `match:cooldown:{userId}`) | 정하는 쪽 세션, 지키는 쪽 메인 (architecture 「데이터 주인」) |
| 아웃박스 | `OutboxEventJpaEntity`의 `ck_outbox_event_aggregate_type`은 `RECORD_CARD`만, 토픽 CHECK는 `(dev\|test\|prod).record-card.music.requested`만 받고 `AggregateType`도 하나다. 같은 CHECK가 손으로 쓴 test · prod DDL에 있다. 쓰는 어댑터는 `RecordCardMusicOutboxAdapter` 하나 | 「아웃박스 일반화」 |
| 메모리 이벤트 | 커밋 뒤 Spring 이벤트 8종(예: `RunningConnectionCloseRequestedEvent`)은 인스턴스가 죽으면 사라진다 | 경계를 넘는 것은 아웃박스나 `scheduled_jobs`처럼 다시 살릴 수 있는 길로 |
| 보안 · WS | HS256 비밀값 하나(`JwtEncoderConfig` · `JwtDecoderConfig`, 블랙리스트 `BlockedTokenValidator`). `JwtHandshakeInterceptor`가 모놀리스 필터 체인에 기대고 `AppVersionFilter`가 WS 업그레이드에도 돈다. 레이어 규칙 ([docs/architecture.md](../../architecture.md))이 허용한 직접 import `WebSocketConfig` → `JwtHandshakeInterceptor` · `RunningWebSocketHandler` | architecture 「인증」 (D-30), 「새 저장소가 따르는 규칙」 |
| 검사 | `settings.gradle`은 루트 프로젝트 하나. `check_conventions.py`는 레이어 방향 · legacy 격리 등을 보고 모듈 경계는 보지 않으며 CI에서 돌지 않는다. ArchUnit · Modulith · Flyway 없음 | 「앱 모양」 「경계 검사」 |

**메인이 러닝 테이블을 읽는 곳** — 새 엔진 방의 기록이 러닝 DB에만 생기기 전에(compose 두 앱 E2E 전, 운영은 M7 전) 모두 사본이나 허용 목록 호출로 바꾼다. 사본은 지금 테이블 그대로다 — 기록 · 조각은 받은 번호(D-90), 구간 · 콤보는 메인 번호(D-92) — 정함 (D-68 · D-90 · D-92, [architecture.md](architecture.md) 「메인 사본과 반영」).

| 읽는 곳 | 지금 코드 | 분리 뒤 |
|---|---|---|
| 기록 카드 FK · 잠금 | `record_cards.running_record_id` → `running_records`(`fk_record_card_running_record`, `ON DELETE CASCADE`, `uk_record_card_running_record`). 7개 트랜잭션이 기록 행을 `PESSIMISTIC_WRITE`로 잠근다 — `RecordCardDraftSaver.save`(`LockOwnRunningRecordPort.lockOwnedBy`), `RecordCardEditDraftSaver.save` · `RecordCardEditor.applyNow` · `RecordCardEditor.checkBeforeDraft` · `DeleteRecordCardHandler` · `RetryRecordCardMusicHandler` · `CompleteRecordCardMusicHandler`(`LoadRecordCardForUpdatePort.loadForUpdate`) | 메인 사본 행을 가리킨다 |
| 7-1 · 카드 상세 | `RunningRecordPersistenceAdapter.loadByPeriod`가 `record_cards`를 LEFT JOIN한다(`activityType`, `21427ea8`). `RecordCardPersistenceAdapter.loadDetail`이 세그먼트 · 세션 · 참가자를 조인한다 | 사본과 카드가 메인 안에 있어 그대로 조인 |
| 함께 뛴 사람 추천 | `FriendRecommendationPersistenceAdapter.loadRanTogether`가 JPQL 문자열 안에서 `RunningRoomSessionJpaEntity` · `RunningPlayerJpaEntity`를 조인한다 — import 검사에 걸리지 않는다 | 사본 |
| 홈 활동 | `HomeNoticeBroadcastRunner` → `RunningActivityReader`(지금 달리는 수 · 최근 셋 · 오늘 · 어제 완주자). `AppStreamEvent`가 `RunningActivity`를 import한다 | 달리는 수는 허용 목록 5, 나머지는 사본 |
| 사용자 상태 | `GetUserStatusHandler` · `SendInvitationHandler` · `RoomChatAccessPolicy`가 `LoadUserStatusPort`를 쓴다. `SendInvitationHandler`는 같은 트랜잭션에서 초대 알림을 쓴다 | 사본 + 허용 목록 4 |
| 결과 조회 6-1 · 6-2 | `GetRunningResultsHandler` · `GetRunningSplitResultsHandler`가 메인 사용자 데이터로 프로필을 채운다 | 메인에 그대로 — 사본으로 응답한다. 참가자 판정은 '넘겨진 방의 참가자', 반영 전 참가자는 '달리는 중' (D-92) |

**지금 탈퇴 경로** — 목표 saga는 [consistency.md](consistency.md) 「계정 탈퇴 saga」.

- **한 트랜잭션이다** — `DeleteAccountHandler.handle`(`@Transactional`): 사용자 잠금 → 스냅샷 → `SettleRunningForAccountDeletionHandler`(참가자 → 방 잠금. 시작 전이면 나가기, 시작했는데 뛰지 않았으면 이탈, 러닝 중이면 끝내기 경로를 그대로 불러 S3 업로드 · 날씨 조회가 탈퇴 트랜잭션 안에서 돈다) → 탈퇴 스냅샷 · 기기 · 사용자 삭제(`ON DELETE CASCADE`) → refresh 토큰 삭제 · access 토큰 차단.
- **트랙을 못 읽으면 전부 롤백된다** — `RunningTrackUnavailableException`을 `AccountDeletionUnavailableException`(503 `ACCOUNT_DELETION_UNAVAILABLE`)으로 바꿔 던진다.
- **`FlushPendingChangesPort`** — 초대를 `LEFT`로 바꾸는 갱신을 커밋까지 미루면 CASCADE가 그 행을 먼저 지워 갱신이 실패하므로 바로 DB에 쓴다.
- **소켓은 같은 인스턴스만 닫힌다** — 커밋 뒤 `RunningConnectionCloseListener`가 그 인스턴스의 연결만 닫는다.

## 앱 모양

`정함 (D-78)` — 같은 저장소의 별도 앱. 이름은 D-61(제안).

```text
runiverse-backend/
├── running-service/            메인 + 옛 엔진 — 지금 그대로
├── running-session-service/     새 러닝 세션 앱 (Spring Boot, 자기 build.gradle · Dockerfile)
│   └── src/main/java/com/runiverse/running_session/
│       └── presentation · application · domain · infrastructure
├── compose.yml                 dev — 두 앱 + Postgres 둘 + Redis 둘 + Kafka · Debezium + 경로 프록시
└── e2e_test/                   경로 프록시 주소 하나로 두 앱을 함께 시험한다
```

| compose 서비스 | 포트 (예) | 비고 |
|---|---|---|
| 메인 `running-service` | 8080 | |
| 세션 `running-session-service` | 8090 | 8081은 관리 포트(「선행 조건」) |
| 경로 프록시 (nginx) | 80 | 운영 ALB 경로 규칙을 흉내 낸다 — 러닝 WS(확정 뒤 이탈 `RUNNING_LEAVE` 포함, D-123) → 세션, 나머지(6-1 · 6-2 포함, D-92) → 메인 ([architecture.md](architecture.md) 「공개 경로」). M1–M2는 메인 엔진 스위치가 옛 엔진이라 러닝 WS도 메인으로 보냈고, M3(12-09)에 세션으로 돌렸다 — 옛 엔진 WS를 보는 E2E는 메인 포트에 바로 붙는다 |
| Postgres 둘 | | 서비스 DB · 러닝 DB |
| Redis 둘 | | 메인 · 세션 (D-49) |
| Kafka + Debezium | | 방 확정 · 참가자 결과가 실제로 오간다 |

- **메인 코드를 import하지 않는다** — 별도 프로젝트라 의존할 수 없다. 같이 쓰던 코드(`TrackFilter` · `TrackAnalyzer` · 폴리라인 · JWT 검증)는 복사하고 골든 트랙 동등성 테스트로 맞춘다.
- **저장소를 나눌 때 폴더를 그대로 옮긴다** — 「단계 M0–M9」 M6 (12-11 옮김).

## 원격처럼

`정함 (D-78)` — 처음부터 따로 띄우므로 저절로 지켜진다. 남은 것은 메인과 말하는 길을 이벤트와 허용 목록으로만 두는 것이다.

| 무엇 | 세션 앱이 갖는 것 |
|---|---|
| DB | 자기 러닝 DB — dev는 compose의 두 번째 Postgres (D-78), test 자리는 [../platform.md](../platform.md) 「test 환경」 |
| Redis | 자기 키 접두어 · 채널 · 리스너 컨테이너와 연결 설정. 세션 Redis(D-49)가 생기면 설정만 바꾼다 — 옮기는 창은 [../platform.md](../platform.md) 「Redis」 |
| 오류 | 자기 오류 코드 + api-spec의 코드 문자열을 그대로 내는 WS 오류 변환기 |
| 메인과 말하기 | 아웃박스 · inbox와 허용 목록 호출([architecture.md](architecture.md) 「동기 호출 허용 목록」)뿐. 메인 빈 · 포트를 부르지 않는다 |
| 사용자 데이터 | 방 확정이 실어 온 값을 참가 행에만 둔다(닉네임 · 사진 키 · 몸무게, 사용자 변경은 진행 중 행만 고친다 — D-97) — 사용자 테이블을 읽지 않는다 |
| 예약 작업 | 자기 `scheduled_jobs` · 채널, DB 행 점유로 한 번만 실행 (D-29) |

## 경계 검사

`정함 (D-54)` — 규칙 목록은 `제안`. 나가는 조건은 위반 0. 12-02(M1) 상태:
- **1 · 2** — 따로 검사하지 않는다. 별도 Gradle 프로젝트라 서로 import하면 컴파일되지 않는다(D-78).
- **3** — M8에 목록 · 검사 스크립트 · CI 단계를 함께 지웠다(12-13, D-140). 12-02에 목록은 219개 파일이었다.
- **4** — M8에 PR 템플릿의 「🔀 옛 엔진」 체크 상자를 지웠다(12-13).
- **5** — 저장소를 나누며 자동 검사(`check_db_boundary.py`)를 없앴다(D-137) — 다른 쪽 코드가 한 저장소에 없어 견줄 목록이 없다. 두 DB는 접속 계정이 달라 다른 쪽 테이블을 읽는 SQL은 실행되지 않고, E2E가 본다.
- **6** — [check_sync_calls.py](../../../.claude/skills/spec-check/scripts/check_sync_calls.py)(12-09, M3, D-130). 메인 `src/main`에서(세션 저장소는 아직 검사가 없다) HTTP 클라이언트(`RestClient` · `WebClient` · `RestTemplate` · `java.net.http.HttpClient` · `HttpURLConnection` · `@HttpExchange` · `@FeignClient`)를 쓰는 파일이 스크립트의 허용 목록에 없으면, 또는 목록의 파일이 더는 쓰지 않으면 종료 코드 1이다. 목록 항목마다 분류(`외부` 또는 architecture 「동기 호출 허용 목록」 `#번호`)를 붙인다 — 지금은 외부 API 3개(메인 OAuth · 날씨)뿐이다. CI(`local-ci` · `backend-ci-cd`) 관문.

| # | 규칙 | 막는 것 |
|---|---|---|
| 1 | 세션 앱 → 메인 import 금지 — 별도 Gradle 프로젝트라 의존할 수 없다(D-78) | 추출이 다시 쓰기가 되는 것 |
| 2 | 메인 → 세션 앱 import 금지 — 별도 프로젝트라 의존할 수 없다(D-78). 메인은 이벤트 계약과 허용 목록 클라이언트로만 닿는다 | 메인이 세션 안쪽에 기대는 것 |
| 3 | ~~옛 엔진 목록(검사가 읽는 파일)의 클래스를 새 파일이 import하면 위반~~ — M8에 지움(D-140) | 옛 엔진을 지울 수 없게 되는 것 |
| 4 | ~~옛 엔진 목록의 파일을 고친 PR은 `mirrored` 라벨이나 세션 저장소 쪽 변경이 있어야 한다~~ — M8에 지움(D-140) | 한 엔진만 고치는 것(「병행 유지」) |
| 5 | JPQL · SQL 문자열 안의 엔티티 · 테이블 이름도 본다 — 다른 쪽 엔티티를 조인하면 위반 | `loadRanTogether`처럼 import를 피한 결합 |
| 6 | 서비스 사이 동기 호출 클라이언트는 허용 목록에 있는 것만 | 목록 밖 호출 (D-52) |

## 선행 수정 F1–F9

M0에서 모놀리스에 먼저 넣는 것은 F1 · F3 · F5–F9 — `정함 (D-66, D-79, D-82, D-83, D-85)`, 11-25에 코드로 넣었다(단위 · 통합 4,118(탈퇴 수정 포함) · E2E 한 대 161 · 두 대 176 통과). F2는 버림(D-80), F4도 버림(D-84). 모놀리스에 넣은 묶음이 비교군 A′다([verification.md](verification.md) 「비교군」). 앱은 바꾸지 않는다 — 다시 붙을 때 전체 트랙 대신 `nextSequence`부터 보내기는 앱 동작이 바뀌는 일이라 넣지 않는다.

| F | 고칠 것 | 지금 코드 |
|---|---|---|
| F1 | **M0 모놀리스 — 됨 (11-25, D-79 · D-82)** — 끝내기를 임대 → 판정(잠금) → 봉인(잠금 밖: 분석 · S3 원본 · 날씨) → 확정(잠금)으로 나눈다. 단계와 지킬 순서는 [runtime.md](runtime.md) 「끝내기」. 새 엔진도 같은 구조로 짠다 | `RunningFinisher`(트랜잭션 없는 지휘자 — 임대 → 판정 → 봉인 → 확정, finally에서 임대 해제) · `RunningFinishSteps`(`judge` · `confirm` 트랜잭션) · `FinishLeaseRedisAdapter`(키 `running:finish-lease:{runningRoomId}:{userId}`, `SET NX PX` + 토큰, `release_finish_lease.lua`로 자기 토큰만 지운다, `running-finish-lease.ttl=30s`). 임대를 본 `RUNNING_FINISH`는 `RunningFinishInProgressException`(코드 `RUNNING_TRACK_UNAVAILABLE`), 목표 도달 자동 종료는 무응답 — 둘 다 `runiverse.running.finish.inprogress`로 센다. `GpsTrackS3Adapter`는 원본 트랙 업로드 요청에만 `apiCallTimeout` 10초 |
| F2 | **버림 (D-80)** — 계산마다 잠근 채 판정한다. 아래는 버린 안: 목표 도달 사전 검사 — 필터 거리를 트랜잭션 밖에서 먼저 보고, 닿았을 때만 확정 트랜잭션을 연다 | `UpdateRunningFinishJudge` → `RunningFinisher.finishOnGoal`이 목표를 넘긴 배치마다 임대를 잡고 판정 트랜잭션(`RunningFinishSteps.judge`, `FOR UPDATE`)을 연다 — 그대로 둔다 |
| F3 | **M0 모놀리스 — 됨 (11-25, D-66 · D-83)** — 강제 종료를 알람(잠금 없이 확인 → 할 일 있을 때만 잠금 → 남으면 1분 뒤 다시 걸기) + 러너마다 워커(`RunningFinisher.finish`)로. 지킬 순서는 [runtime.md](runtime.md) 「강제 종료 · 청소기」 | `ForceFinishRunningRoomHandler`(자기 트랜잭션을 열지 않는다)가 잠금 없이 방 · 참가자를 읽고, 미출석 `JOINED`나 뛰는 사람 없는 열린 방이 있을 때만 `ForceFinishSteps.settle`(참가자 → 방 잠금, 다시 읽은 값으로 이탈 · 방 닫기). 뛰는 사람이 남으면 1분 뒤로 다시 걸고, 커밋 뒤 `ForceFinishRunnerDispatcher`가 `forceFinishExecutor`(스레드 4 · 대기 100)에서 러너마다 `FinishRunningUsecase`(forced=true)를 부른다. `RunScheduledJobHandler`는 실행한 행을 이력으로 두고 실행기가 돌려준 시각으로 새 행을 넣는다(`ScheduledJob.retryAt`, `UNIQUE (job_type, target_id, execute_at)`) — 커밋 뒤 `ScheduledJobCreatedEvent`로 새 ID의 타이머를 건다. 실행 시각 전의 이른 발화는 건너뛴다. 간격 `running-force-finish.retry-interval=1m`, 상한 시작 + 6시간 + `retry-window=7h` — 넘긴 알람도 한 번은 워커에 넘기고 다시 걸지 않는다(마지막 시도 실패는 ERROR) |
| F4 | **버림 (D-84)** — `app_versions` 30초 캐시를 넣지 않는다. 커넥션 대기는 F5 지표로 본다 | `AppVersionFilter`가 WS 핸드셰이크를 포함한 요청마다 잠금 없이 읽는다 — 그대로 둔다 |
| F5 | **M0 모놀리스 — 됨 (11-25, D-66)** — Hikari를 명시한다 — 풀 크기(비교군 사이 DB 연결 총량을 같게), `connectionTimeout`은 앱의 끝내기 대기보다 짧게, 누수 감지 | `spring.datasource.hikari.*` — `pool-name=main`, `maximum-pool-size=${DB_POOL_MAX_SIZE:10}`, `minimum-idle=${DB_POOL_MIN_IDLE:10}`, `connection-timeout=${DB_POOL_CONNECTION_TIMEOUT_MS:5000}`, `leak-detection-threshold=${DB_POOL_LEAK_DETECTION_MS:10000}`, 기존 `reWriteBatchedInserts`. 시간 값은 밀리초 숫자만 받는다(`3s`는 기동 실패) |
| F6 | **M0 모놀리스 — 됨 (11-25, D-66)** — liveness = `livenessState`, readiness = `readinessState`(db · redis 뺌). 대상 그룹 검사는 readiness이고 ASG(ELB 방식)도 같은 판정을 따른다. liveness는 EKS livenessProbe(재시작)용이다 — 이유는 [../platform.md](../platform.md) 「지금 (11-25 기준)」 health 행 | `management.endpoint.health.probes.enabled=true`, 그룹 `liveness`(`livenessState`) · `readiness`(`readinessState`). 기존 `/actuator/health`는 DB · Redis를 합친 진단용 그대로다. `SecurityConfig`가 `/actuator/health` · `/actuator/health/liveness` · `/actuator/health/readiness` · `/actuator/prometheus`를 인증 없이 연다. 대상 그룹 검사 경로는 배포 뒤 바꾼다(「단계 M0–M9」 M0) |
| F7 | **M0 모놀리스 — 됨 (11-25, D-66 · 두 줄 11-30, D-87)** — `running:room:*` 전용 리스너 컨테이너와 상한 있는 실행기 두 줄 | `RunningChannelConfig`의 `runningRoomChannelContainer`(`RunningRoomSubscriber`가 쓴다, 받은 스레드에서 `RunningRoomListener`를 바로 부른다)에서 리스너가 종류로 나눠 넣는다 — 큰 줄 `runningRoomListenerExecutor`(진행 · 콤보, `room-replace-N`, 스레드 `${RUNNING_ROOM_LISTENER_THREADS:8}` · 대기 줄 `${RUNNING_ROOM_LISTENER_QUEUE_CAPACITY:5000}`), 작은 줄 `runningRoomControlExecutor`(`FINISHED` · `SUPERSEDE`, `room-control-N`, `${RUNNING_ROOM_LISTENER_CONTROL_THREADS:2}` · `${RUNNING_ROOM_LISTENER_CONTROL_QUEUE_CAPACITY:1000}`). 넘치면 `RunningRoomMessageDropHandler`가 버리고 첫 버림은 바로, 그 뒤 10초에 한 줄(큰 줄 WARN, 작은 줄 ERROR — 원인 값 포함) + `runiverse.running.room.dropped{lane,event}` · `runiverse.running.room.queue{lane}`, 알람은 [metrics-convention.md](../../metrics-convention.md) 「알람」. 매칭 · 알림 · 예약은 기존 `runningChannelContainer`(`@Primary`) |
| F8 | **M0 모놀리스 — 됨 (11-25, D-66)** — 컨테이너 힙 비율 `MaxRAMPercentage`. EKS 파드 제한을 둔 뒤의 값은 「정하지 않은 것」 4 | Dockerfile `ENV JVM_MAX_RAM_PERCENTAGE=50.0`, `ENTRYPOINT`가 `exec java -XX:MaxRAMPercentage=${JVM_MAX_RAM_PERCENTAGE}`로 넘긴다 — `exec`라 java가 PID 1이고 SIGTERM이 닿는다. `docker run`에 `--memory` 제한이 없어 서버 전체 메모리 기준이다(t3.small 2GB → 힙 약 1GB) |
| F9 | **M0 모놀리스 — 됨 (11-25) · graceful 종료만 (D-85)** — EC2는 등록 해제가 SIGTERM보다 먼저라 readiness 내림 · `RUNNING_START` 거절 · 4500 나눠 닫기 · SSE 완료는 EKS에서 한다(「선행 조건」 드레이너 · SSE 행). prod 시작 템플릿의 정지 대기는 확인할 운영 값 | `server.shutdown=graceful`, `spring.lifecycle.timeout-per-shutdown-phase=${SHUTDOWN_TIMEOUT:20s}`. test 배포(`backend-ci-cd.yml`)는 `docker stop -t 30` + `docker rm`, `docker run --stop-timeout 30` |

- **EKS의 계획 종료**(readiness 내림 · `4500` 나눠 닫기 · SSE 완료)는 순서와 시간이 [runtime.md](runtime.md) 「계획 종료」, 파드 값이 [../eks.md](../eks.md) 「계획 종료」에 있다. 닫기 코드는 `4500`을 다시 쓴다 — `정함 (D-42)`.
- **나가는 조건** — A′(F9 포함)의 ASG 배포는 graceful 종료만이라 `K-SC1-5`(나눠 닫기)는 EKS(B2)에서 본다(D-85). 끝내기 수정(F1)의 효과는 SC9의 A′를 1차 run 14와 대략 견주어 보고(D-79 · D-95), 끝내기 기준 `K-SC9-5`는 M5 뒤 같은 날 A′와 새 엔진에서 본다(채택한 행만, D-95). A′만으로 풀린 근거는 분리 근거에서 뺀다([verification.md](verification.md) 「판정과 결과」).

## 선행 조건

`제안` — F1–F9 밖에서, 나누기와 EKS 전에 앱이 갖출 것. 포트와 역할의 단일 집이다.

**포트**

| 포트 | 쓰임 | 누가 닿는가 | 상태 |
|---|---|---|---|
| 8080 | 공개 — REST · SSE · WS (`/api/v1`) | ALB | 운영 중 |
| 8081 | 관리 — `management.server.port`, `/actuator/health/**` · `/actuator/prometheus` | 대상 그룹 검사 · Prometheus | 제안 |
| 8082 | 내부 — 허용 목록 호출만 받는 별도 커넥터(`/internal/**`) | 상대 서비스만. ALB는 내부 경로를 404로 막는다([architecture.md](architecture.md) 「공개 경로」) | 제안 (D-53) |

- 관리 포트로 옮길 때 대상 그룹 검사 경로와 Prometheus 수집 대상을 같이 바꾼다 → [../platform.md](../platform.md) 「관측」 「확인할 운영 값」.

**역할** — 이미지 하나를 env의 역할 값으로 나눈다. 비교군 B0(같은 jar 두 함대)와 EKS E3이 쓴다. 값 이름은 구현 PR에서 정한다.

| 역할 | 켜는 것 | 끄는 것 |
|---|---|---|
| `main` | 공개 REST · SSE, 메인 예약 작업(타이머 · `ScheduledJobRecoveryRunner` · `schedule:job` 리스너), Kafka 컨슈머(`KAFKA_CONSUMER_ENABLED`) | WS 엔드포인트 |
| `session-ws` | WS 엔드포인트 (결과 조회는 메인, D-92) | 예약 작업, 컨슈머 |
| `session-worker` | 러닝 예약 작업(`RUNNING_START` · `RUNNING_FORCE_FINISH`), 세션 inbox 컨슈머, 내부 API | WS 엔드포인트, 공개 REST |

**나머지**

| 조건 | 지금 | 언제 |
|---|---|---|
| **드레이너** — `WebSocketDrainer`(`SmartLifecycle`)가 SIGTERM에 readiness 내림 · 새 `RUNNING_START` 거절 · `4500` 나눠 닫기 · 끝내기 중 소켓의 ack 뒤 닫기를 맡는다 — 순서와 시간은 [runtime.md](runtime.md) 「계획 종료」 | 없다. graceful 종료 · 대기 상한은 F9로 있다 | EKS (D-85) |
| **main-api SSE 종료** — 종료 때 열린 SSE(매칭 스트림 · 앱 스트림)를 먼저 완료해 앱이 지금 계약대로 다시 붙고 graceful이 대기 상한을 다 쓰지 않게 한다. 파드 값은 eks 「계획 종료」 main-api 열 | 없다. EC2에서는 등록 취소 지연 끝에 ALB가 끊고, 서버는 다음 keep-alive(15초) 안에 정리한다 | EKS (D-85) |
| **JVM · 컨테이너** — JVM 옵션 `ExitOnOutOfMemoryError` · DNS 캐시 시간(힙 비율은 F8), Tomcat keep-alive(값은 [runtime.md](runtime.md) 「연결 시간 제한 사슬」), 기반 이미지 digest 고정 | `ENTRYPOINT`에는 `-XX:MaxRAMPercentage`만 있다(F8). Tomcat keep-alive 설정 없음, `eclipse-temurin:21-jre` 태그 | M0 |
| **서버 쪽 빈틈 감지** — 배치의 첫 `sequence`가 저장된 마지막 + 1보다 크면 `RUNNING_TRACK_UNAVAILABLE`로 다시 보내게 한다. Redis 재시작 손실(AOF everysec)을 계약 변경 없이 덮는다 | 없다 | M0 |
| **인스턴스를 넘는 수정** — 탈퇴 소켓 닫기를 모든 인스턴스로, 늦은 DISCONNECTED(`CloseSupersededSessionHandler`가 닫기 전에 표에서 빼고 나간다 — 새 엔진에서만, 등록 시각 가드와 함께, D-118 · [runtime.md](runtime.md) 「다중 인스턴스」), `StartRunningHandler`가 지금 ≥ `start_at`이면 멱등 시작 | `RunningConnectionCloseListener`는 같은 인스턴스만 닫는다 | M0–M3 |
| **끝내기에서 정책 빼기** — 페널티 · 쿨다운 · 평균 페이스를 끝내기 확정 밖의 반응으로. 옛 엔진 동결이 지켜지려면 필요하다 | `RunningFinishSteps.confirm` 트랜잭션 안 | M3 — 결과 반영이 메인 쪽이 된 뒤(D-92) 옛 엔진 동결에 아직 필요한지 M3에서 다시 본다(D-116) |
| **끝내기 칸막이** — 동시에 도는 끝내기 수에 상한 | 강제 종료 워커만 `forceFinishExecutor`(스레드 4)로 묶인다(F3). 사용자 종료 · 목표 도달 종료는 상한 없음 | M0 |
| **지표** — WS 연결 게이지 · 닫기 코드별 수 · 끝내기 단계 타이머 · Tomcat 스레드. 이름은 [metrics-convention.md](../../metrics-convention.md) 예정 행을 코드보다 먼저 쓴다 | 게이지 없음 | M0 |
| **로그** — k8s 프로필은 stdout ECS, 파일 appender 끔, WS · 컨슈머 경로 MDC | `logging.file.name`이 파일로 쓴다 | M0 (E1) |
| **CI** — 경로 필터 · prod 빌드가 테스트를 돈다. `MultiInstanceE2eTest`는 CI에 넣지 않고 로컬 `E2E_MULTI_INSTANCE=true`로 돌린다(D-86) | 경로 필터 없음 · `backend-cd-prod.yml`이 `bootJar -x test` | M0 |
| **CI (배포물 둘)** — `E2E_WS_BASE_URL`로 WS를 따로 가리킨다 · 계약 테스트 · Kafka를 낀 서비스 사이 E2E | `E2eTestSupport`가 `E2E_BASE_URL` + `/ws/running`으로 WS 주소를 만든다. 계약 테스트(공용 픽스처)와 Kafka를 낀 E2E는 M2에 들어갔다 | M3 — WS 주소 분리는 러닝 WS가 세션으로 가는 M3에(D-116) |

## 아웃박스 일반화

`제안` — 받는 쪽 DLT · 건너뜀 알람 · 대조는 `정함 (D-51)`, 보관은 DB 표로 `정함 (D-105 · D-110)`.

- **쓰는 길을 하나로** — `OutboxEventWriter`(종류 · 대상 ID · 토픽 · 본문)를 두고 업무 이름 포트 뒤에 둔다(지금 `RecordCardMusicOutboxAdapter`가 `RequestRecordCardMusicPort` 뒤에 있는 것처럼). UUIDv7 id · 환경 접두어 토픽 · 본문 만들기를 어댑터마다 되풀이하지 않는다. 메인과 세션 둘 다.
- **CHECK를 먼저 넓힌다** — `ck_outbox_event_aggregate_type` · 토픽 CHECK · `AggregateType`을 새 이벤트에 맞게 넓히고, 같은 변경을 손으로 쓴 test · prod DDL에 배포 전에 넣는다 — 빠지면 업무 트랜잭션이 롤백돼 500이다. erd `outbox_events`도 같은 PR에서.
- **메인 쪽 새 이벤트는 커넥터를 바꾸지 않는다** — EventRouter가 `topic` 열로 보낸다(`route.by.field`).
- **러닝 DB는 자기 아웃박스 · 커넥터를 갖는다** — `outbox_events` · `cdc_heartbeats` · 두 번째 슬롯 — [../platform.md](../platform.md) 「러닝 DB CDC」.
- **받는 쪽은 결과 이벤트 전에 막는다** — 메인 음악 완료 inbox는 처리하지 못한 메시지를 ERROR로 남기고 건너뛴다. 결과 이벤트는 메인 보관 표(D-110)에 남기고, 건너뜀 알람 · 대조를 만든다 — [../outbox-inbox.md](../outbox-inbox.md) 「받는 쪽 — Inbox」.
- 이벤트마다 [../outbox-inbox.md](../outbox-inbox.md) 「새 이벤트를 더할 때」를 따른다. 이벤트 후보는 [architecture.md](architecture.md) 「이벤트 (후보)」.

## 라우팅

`정함 (D-78)` — 방마다 엔진을 고르는 라우터는 두지 않는다(D-36을 바꿨다).

- **공개 주소는 경로 규칙으로 나눈다** — dev는 compose의 경로 프록시, 운영은 ALB([architecture.md](architecture.md) 「공개 경로」).
- **메인에 엔진 스위치 하나** — 마감하는 순간 한 번만 본다(D-99). 세션이면 메인은 방 확정 이벤트만 쓰고 `RUNNING_READY` · `RUNNING_START` · `RUNNING_FORCE_FINISH` 예약을 거둔다 — 세션이 방 확정으로 같은 셋을 건다. 옛 엔진이면 건드리지 않는다. 예약 다섯은 지금처럼 모두 방을 만들 때 건다(D-135). 방마다가 아니라 전체 스위치다.
- **ALB 가중치 대상 그룹은 쓰지 않는다** — 가중치는 연결 단위라 한 방의 참가자가 두 서비스로 갈린다.

## 진행 중 방과 되돌리기

`정함 (D-78)`

1. **전환은 진행 중 방이 0일 때 한다** — 조용한 시간(05:00–06:00 KST)에 진행 중 방 0(`STARTED`뿐 아니라 확정 뒤 시작 전 `MATCHED`도, D-99)을 확인하고, 메인 엔진 스위치를 세션으로 돌린 뒤 ALB 경로 규칙을 건다. 옛 엔진의 진행 중 방을 세션으로 옮기지 않는다.
2. **되돌리기도 같은 순서를 거꾸로** — 세션 방이 진행 중이면 경로를 되돌릴 때 그 방이 끊긴다(ALB는 방 번호로 나누지 못한다). 그래서 되돌리기는 조용한 시간에 하고, 슬롯 시간의 결함은 고쳐서 앞으로 간다.
3. **test에서 전환과 되돌리기를 한 번씩 연습한다** — M7 전에.

| # | 되돌리기 | 걸리는 시간 | 쓸 수 있는 때 |
|---|---|---|---|
| 1 | ALB 경로 규칙을 모놀리스로 + 메인 엔진 스위치를 옛 엔진으로 | 분 | M7부터 M8 전까지, 진행 중 세션 방이 0이고 결과 경로가 다 비었을 때 — 세션 아웃박스 미발행 0 · 메인 컨슈머 지연 0 · 최근 창 대조 누락 0. 되돌린 뒤에도 세션 커넥터와 러닝 DB는 다 비울 때까지 둔다(D-92) |

## 병행 유지

`정함 (D-78)` — M1부터 M8까지 옛 엔진(운영)과 새 앱(dev · test)이 함께 있다.

1. **옛 엔진은 M1부터 얼린다** — 데이터 손실 · 장애 · 보안 · 끝내기 폭주 회귀만 고친다. 고치면 세션 저장소에도 같은 수정을 낸다.
2. **새 실시간 기능은 새 앱에만** — 운영에 나가는 것은 M7 뒤다.
3. **`TrackFilter` · `TrackAnalyzer`는 골든 트랙 동등성 테스트를 지난다** — 익명화한 실제 트랙으로 옛 것과 새 것을 견준다. 한쪽만 바꾸면 같이 바꾸거나 '의도한 차이'로 날짜와 함께 decisions.md에 적는다. 12-09부터 두 앱의 `GoldenTrackEquivalenceTest`가 `contracts/golden-tracks/`의 같은 기대값(옛 엔진으로만 만든다)과 견준다. 복사한 클래스의 글자 비교(D-132 4)는 저장소를 나누며 없앴다(D-137).
4. **메인 기능은 그대로 간다** — 매칭 · 채팅 · 기록 목록 · 기록 카드는 새 앱이 베끼지 않는다. 결합은 이벤트 계약뿐이고 더하기만 한다.
5. **기간을 정한다** — M1에서 M7까지 목표 기간을 decisions.md에 적고, 넘으면 이유를 적는다.

## 단계 M0–M9

`정함 (D-22, D-78)` — 새로 만들기 → 검증 → 별도 저장소 → 운영 전환 → 지우기의 순서. 단계를 쪼갠 모양은 `제안`, M6을 M7 앞에 두는 것은 `정함 (D-62)`. 진행 상태는 [README.md](README.md) 「진행 단계」. 순서가 바뀌어도 번호는 다시 매기지 않는다.

### M0 기준선 · 선행 수정

옛 엔진만, test와 운영. 겹치는 EKS 단계: E0 · E1.
- [ ] 0단계 운영 증거 (11-25 ASG · Kibana · Grafana까지, SQL 집계 · 대조일 · REST 비율 · CPU 크레딧은 남았다) — [RUNBOOK](../../../load_test/msa/RUNBOOK.md) 「0. 운영 증거」 → [RESULTS](../../../load_test/msa/RESULTS.md) 「0. 운영 증거」
- [ ] 앱 재접속 값을 받아 [runtime.md](runtime.md)에 넣는다
- [ ] 하네스 v2([load_test/msa/README.md](../../../load_test/msa/README.md))와 PREREG 정리(동결은 첫 측정 회차 전, D-95) — ack 없는 기록 검사와 불변식 SQL(I1 · I2 · I4)을 「무결성 검사」에 둔다
- [x] ~~비교군 A 기준선 — SC0 관문, 그다음 SC1 · SC3 · SC4 · SC9 · SC10~~ — 버림 (D-95), M0 효과는 1차 캠페인 run 14와 대략 견준다
- [x] F1 끝내기 구조 (D-79, D-82) — 코드 · 단위 · 통합 · E2E 11-25(두 인스턴스: 임대가 인스턴스를 넘어 보이고, 다른 인스턴스로 다시 붙어 끝내도 기록이 하나다). 탈퇴 정리가 임대에 막히면 500이 아니라 503 `ACCOUNT_DELETION_UNAVAILABLE`로 돌려보낸다(11-25 수정 — 정리 중 끝내기를 부르는 경로가 '처리 중' 예외를 받지 못했다). 효과는 M5 뒤 A′ 측정에서 1차 run 14와 대략 견준다(D-95)
- [x] F3 강제 종료 (D-83) — 코드 · 단위 · 통합 · E2E 11-25(두 인스턴스: 두 번째 인스턴스를 SIGTERM으로 재시작한 뒤 기동 복구가 미출석 이탈 · 러너 확정 · 방 닫기 · 1분 뒤 다시 걸기를 한다)
- [x] F5 Hikari 명시 (D-66) — E2E 11-25: 누수 경고 0 · 대기 시간 초과 0 · 최장 사용 0.33초
- [x] F6 health 그룹 (D-66) — E2E 11-25(두 인스턴스 probe UP). Redis를 멈추면 기존 health는 15초 넘게 답하지 않고 readiness는 바로 UP. 운영 대상 그룹 검사 경로는 12-11 14:57에 `/api/v1/actuator/health/readiness`로 바꾸고 6분 동안 healthy를 확인했다
- [x] F7 러닝 방 채널 전용 컨테이너 + 상한 있는 실행기 (D-66) — E2E 11-25 · 두 줄(D-87) E2E 11-30
- [x] F8 힙 비율 (D-66) — 11-25 이미지에서 기본 50 · 덮어쓰기 40 확인, E2E는 F9와 함께
- [x] F9 graceful 종료 (D-85) — 11-25 컨테이너 `docker stop`에 'Graceful shutdown complete'(남은 일이 없으면 0.4초), 두 인스턴스 E2E에서 두 번째 인스턴스를 SIGTERM으로 재시작. 나눠 닫기는 EKS. **남은 것: prod 시작 템플릿 `docker run --stop-timeout`이 30초인지 확인(개발자)**
- [x] ~~F4 `app_versions` 30초 캐시~~ — 버림 (D-84)
- [ ] 「선행 조건」의 M0 행
- [x] ~~비교군 A′로 다시 잰다 — 'A vs A′' 장~~ — M5 뒤 A′ · B2 측정으로 옮김 (D-95)

**나가는 조건** — 다중 인스턴스 E2E가 로컬에서 통과하고(D-86) prod 빌드가 테스트를 돈다. 측정 조건(`K-SC0-*` · `K-SC9-5`)은 M5 뒤 A′ · B2 측정에서 본다(D-95) — M1을 막지 않는다. 새 지표는 그 지표가 든 이미지가 나오는 단계로 옮긴다.

### M1 별도 앱 뼈대 + compose (D-78)

같은 저장소. 겹치는 EKS 단계: E2.
- [x] `running-session-service/` — Spring Boot 앱, 자기 `build.gradle` · Dockerfile, base package `com.runiverse.running_session` — 「앱 모양」 (12-02 — 의존성은 쓰는 것만, DB · Redis · Kafka는 M2 · M3에서. Dockerfile 기반 이미지는 A′와 같은 digest로 고정 — 메인은 태그 그대로라 B2 빌드 때 기반 층을 견준다)
- 바뀜 — 루트 `compose.yml`은 따로 두지 않는다(12-02). 개발도 E2E compose를 쓴다 — 두 앱 + 프록시는 기본, Kafka + Debezium · 러닝 DB · 세션 Redis는 `cdc` 프로필(M2)
- [x] E2E compose(`e2e_test/compose.yml`)에 세션 · 경로 프록시(`e2e_test/proxy/nginx.conf`, 8000) — 세션은 이미지 변수(`E2E_SESSION_IMAGE`)로만 받는다. `run-e2e.sh`는 프록시 주소로 돈다 (12-02, 두 인스턴스 E2E 177개 통과)
- [x] 경로 프록시 설정 — architecture 「공개 경로」와 같은 규칙. 길만 나누고 ALB의 막기 규칙(403 · 404)은 흉내 내지 않는다(E2E가 health · 옛 경로를 부른다). 단 M1–M2는 메인 엔진 스위치가 옛 엔진이라 러닝 WS(20번 규칙)도 메인으로 보낸다 — M3에서 스위치와 함께 세션으로 돌린다
- [x] JWT 검증만(HS256, D-30 임시안 — 측정까지 그대로) · 자기 오류 코드(401 JSON은 메인과 같은 모양). 세션 핸드셰이크는 메인 Redis · DB를 읽지 않는다 (12-02). WS 오류 변환기는 WS 핸들러와 함께 M3로 옮겼다
- [x] CI에 새 앱 빌드 · 테스트를 더한다 — `local-ci` · `backend-ci-cd`(E2E 전에 세션 이미지를 굽는다) · `loadtest-image.yml`(세션 test · bootJar). 경로 필터는 외부 action이 필요해 두지 않는다 — 세션 테스트가 길어지면 다시 본다 (12-02)
- [x] 경계 검사 — 「경계 검사」의 12-02 상태(목록 · 검사 스크립트 · CI · PR 템플릿 상자)
- [ ] 옛 엔진 동결 시작(「병행 유지」 1) · M1–M7 목표 기간을 decisions.md에 적는다(「병행 유지」 5)
- 옮김 — 핸드셰이크 최소 버전 관문과 폐기 토큰(블랙리스트) 읽기 — 12-08 D-117: 최소 버전은 세션이 보지 않고(스플래시 관문), 폐기 토큰은 ES256과 함께 M7 전에 정한다

**나가는 조건** — compose 하나로 두 앱이 뜨고, 기존 E2E가 프록시 주소로 고치지 않고 통과한다(러닝 WS도 메인으로 간다 — 새 앱은 아직 받는 길이 없다). 경계 검사가 CI에서 위반 0이다. — 12-02 충족: E2E compose(두 앱 + 프록시)에서 두 인스턴스 E2E 177개 통과, 경계 검사 위반 0, Local CI 통과

### M2 계약 (아웃박스 · CDC · inbox, DLT)

메인 쪽 아웃박스 · inbox와 새 앱 쪽을 함께. dev는 E2E compose의 Kafka + Debezium으로 이벤트가 실제로 오가고(D-78 · D-109), 운영과 같은 CDC 절차(RDS · 슬롯 · 경보)는 test에서 본다 — test 확인은 세션을 test에 올리는 M5로 옮겼다(D-116). 겹치는 EKS 단계: E5(데이터).
- [x] 확인했다 — 앱이 기록 목록에서 6-1 · 6-2를 다시 연다(12-01, `record_page.dart:121`). 6-1 · 6-2를 메인이 응답하므로 옛 방 복사는 필요 없다(D-92). 넘기기(D-71) · 사본 모양(D-68 · D-92)은 정했다
- [x] 이벤트 본문을 api-spec 14장에 먼저 쓴다 — 방 확정 · 사용자 변경 · 참가자 결과 · 방 콤보 · 탈퇴 정리 요청 · 완료 (D-71, D-72, D-89, D-91, D-92) — 12-02 초안(`제안`, 14-1 ~ 14-6). 내부 API는 D-98로 쓸 것이 줄었다(당겨 오기 버림)
- [x] 「아웃박스 일반화」 — 쓰는 길, CHECK, 손 DDL (12-03) — 메인 아웃박스 쓰기를 `OutboxEventWriter` 하나로 모으고 CHECK(집계 종류 · 토픽)를 방 확정 · 사용자 변경까지 넓혔다. test · 운영 CHECK 넓히기는 손 DDL(maintenance-checklist)
- [x] 메인 보내기 — 방 확정(14-1) · 사용자 변경(14-2) 아웃박스 (12-03, D-108). 엔진 스위치 행(`running_engine_switch`)을 M2에 만들어 방 확정은 `SESSION`일 때만 쓴다 — test · 운영은 `LEGACY` 행. 모집 마감 · 혼자 달리기 방 생성 트랜잭션에서 쓰고, 못 읽은 참가자는 빼고 ERROR. 사용자 변경은 닉네임 · 사진 반영 · 사진 삭제 때 사용자 잠금 뒤 다시 읽어 쓴다. 탈퇴 끝(`deleted=true`)은 M3 saga
- [x] 러닝 DB 스키마(D-100 · D-103) — 12-02: 방 · 참가 · 예약 · 아웃박스 · inbox · 보관 표(D-105)를 엔티티 `@Check`와 함께 넣고 E2E에서 표 · CHECK · publication이 생기는 것을 봤다. 기록 · 조각 표와 IDENTITY 1,000,000은 M3(엔진과 함께). test · 운영 손 SQL은 배포 전에 쓴다 — 로컬 · E2E는 JPA 자동 생성 뒤 세션 앱 `resources/db/running-db-extra.sql`(IDENTITY 1,000,000 · publication · 하트비트 표)을 자동으로 돌린다(`spring.jpa.defer-datasource-initialization` + `spring.sql.init`). test · 운영은 손 SQL과 같은 파일을 사람이 돌린다. 엔티티도 메인처럼 `@Check`를 둔다. 참가 행에 `cooldown_until`. 세션이 갖는 것은 architecture 「데이터 주인」 · D-97 — 참가 행에 프로필 · 몸무게, 사용자 표 없음
- [x] 세션 inbox — 방 확정 · 사용자 변경 받기(12-02, D-104 – D-107). 방 확정은 건너뛰지 않고 보관 표에, 사용자 변경은 건너뛴다([../outbox-inbox.md](../outbox-inbox.md) 「처리할 수 없는 메시지」). 로컬 앱 + compose Kafka · 러닝 DB로 실제 메시지를 보내 확인했다 — 넣기 · 예약 셋 · 같은 이벤트 거름 · 같은 방 그대로 · 솔로 예약 없음 · 계약 위반과 모르는 방 종류 보관 · 프로필 사본 반영 · 러닝 DB를 내린 동안 보관하지 않고 다시 받아 처리. 남은 것: 탈퇴 정리 요청(14-5) 받기(M3 saga), test 서버에서 SASL_SSL로 받기(M5, D-116). 보관 알람 지표는 12-08에 넣었다(D-114)
- [x] 메인 사본 전용 쓰기 — 받은 번호로 `INSERT … ON CONFLICT DO NOTHING`(D-90 · D-111 5, 12-08). 러닝 DB IDENTITY와 두 번째 커넥터 · 슬롯은 M3로 옮겼다
- [x] DLT · 건너뜀 알람 (D-51) — 보관은 양쪽 DB 보관 표(D-105 · D-110), 알람 지표는 `runiverse.kafka.messages`(메인 · 세션, 12-08, D-114) — metrics-convention 「알람」. 대조는 M3로 옮겼다(D-114)
- [x] 결과 리스너를 켜기 전 D-92 「켜기 전에 갖출 것」 중 메인 쪽 — Redis 오류 다시 받기(결과 받기 오류 처리기) · 명령 타임아웃 2초(`REDIS_COMMAND_TIMEOUT`), 구간 배치 INSERT(메인 시퀀스, D-111), 파티션 3 · 메인 리스너 인스턴스당 1(D-115, 12-08). 나머지는 M3로 옮겼다(D-115). 켜는 순서는 maintenance-checklist(토픽 · 권한 → 이 항목 · D-99 → 전용 설정 켜기, D-110)
- [x] 계약 픽스처를 생산자 · 소비자 테스트가 함께 쓴다. 같은 이벤트 id를 두 번 받으면 행이 하나다 — 12-08: 저장소 루트 `contracts/kafka/{토픽}/`(방 확정 · 사용자 변경)를 두 서비스 테스트가 리소스로 읽어 메인 본문은 STRICT 비교, 세션 리스너는 모든 칸 확인. 중복은 E2E `ContractDuplicateDeliveryE2eTest`가 픽스처를 브로커에 같은 id로 두 번 넣어 inbox · 방 한 줄, 보관 0을 본다. 결과 토픽 픽스처(`running-room.result/` 셋)는 메인 결과 받기와 함께 만들어 메인 리스너 테스트가 읽는다 — 세션 보내기(M3)가 같은 파일과 본문을 비교한다
- [x] 결과 반영 설계 — 12-08 정함(D-110 · D-111). 평균 페이스는 옛 엔진 밖 공용 클래스로 옮겨 `RunningFinishSteps`도 부른다 · 참가 행을 (방, 사용자)로 먼저 잠근다(참가 → 방) · 방 상태는 조건부 UPDATE · 쿨다운은 절대 시각 · 기록 · 조각은 같은 번호면 넣지 않고 주인이 다르면 보관 · 콤보는 도메인 없이 자연키 · 대상이 없으면 보관 — architecture 「메인 사본과 반영」
- [x] 메인 결과 받기(14-3 · 14-4, D-110 · D-111 · D-112) — 12-08: inbox 봉투와 결과 반영 서비스를 나눠 14-6 · 대조가 다시 쓴다. 전용 설정 `kafka.consumer.running-result.enabled`(기본 꺼짐), 그룹 `{env}.running-service.running-room-result`, inbox엔 요약. 메인 보관 표 `inbox_archived_events`(test · 운영은 손 DDL). E2E는 메인 결과 리스너를 켜고 테스트가 픽스처를 Kafka에 넣는다 — 메인도 평문 접속이면 계정 · CA 검사를 건너뛴다. 같은 결과를 새 id로 다시 보내 사본 SQL을 돌리고, 반영 뒤 6-1 · 6-2 · 7-1을 불러 본다(D-112 13) — `RunningRoomResultE2eTest`(쿨다운 네 경우 · 콤보 · 보관 뒤 다음 메시지 받기 포함), 앱 두 대에서도 통과
- [x] 결과 리스너를 켜기 전 — SESSION 확정 방에서 메인 '나가기'(`CancelMatchHandler`)를 막는다 — 12-08: 지금 스위치 + 확정 뒤 상태로 보고 409 `MATCH_LEAVE_UNAVAILABLE`(D-113). 막지 않으면 메인이 참가자를 먼저 끝내 그 참가자의 결과가 반영 4단계에서 멈추고, 그 결과가 실은 방 닫기도 적히지 않는다(D-112 범위 밖)
- [x] 경계 검사 규칙 5(SQL 문자열의 다른 쪽 테이블)를 넣는다 — 러닝 DB가 생긴다 (12-08, 「경계 검사」 5)
- [x] `infrastructure/metrics/running/`에 메인 결과 반영 지표(`runiverse.running.replica.*`)를 둘 때 옛 엔진 목록은 클래스 단위라 그대로 둔다 — `replica.lag`는 새 포트 · 어댑터(`RecordReplicaMetricPort` · `ReplicaMetricAdapter`)로 두었다(12-08). `replica.missing`은 대조 작업(D-51 항목)과 함께
- [x] 개발용 인프라 — 루트 compose 대신 E2E compose: 러닝 DB · 세션 Redis · Kafka 4.1.2(KRaft 1대) · Debezium Connect 3.7.1.Final · 커넥터 둘 등록(`e2e_test/kafka/`), 메인 Postgres는 `wal_level=logical`. 호스트 포트는 15432 · 15433 · 16379 · 16380 · 19092 (12-02 — 메인 커넥터는 테이블이 생긴 뒤 RUNNING 확인, 러닝 커넥터는 세션 스키마 · publication이 들어와야 돈다)
- [x] 기본 E2E는 Kafka + Debezium으로 돈다(D-78 · D-109, 12-03) — Kafka · Connect를 기본으로 띄우고(세션 Redis만 `cdc` 프로필), `kafka-init`이 세션 구독 토픽을 미리 만든다. `run-e2e.sh`가 앱이 표를 만든 뒤 하트비트 표 · 스위치(`SESSION`)를 넣고 커넥터를 등록해 RUNNING까지 기다린다. `RoomConfirmedCdcE2eTest`가 혼자 달리기 방 생성 · 닉네임 변경이 러닝 DB에 닿는지 본다. 운영과 같은 CDC 절차는 test에서

**나가는 조건** (D-116에서 다시 썼다) — 두 방향 계약이 E2E로 통과한다: 메인 보내기 → 진짜 CDC → 세션 받기(방 확정 · 사용자 변경), 계약 픽스처 → 결과 토픽 → 메인 반영(14-3 · 14-4) · 6-1 · 6-2 · 7-1. 같은 이벤트를 두 번 받아도 한 벌이고, 처리하지 못한 메시지는 보관되고 지표로 센다. 다중 인스턴스 E2E 통과(D-86). 경계 검사 3 · 5 위반 0. — 12-08 충족: 다중 인스턴스 E2E 187개 통과, 경계 검사 위반 0. 예전 조건 가운데 세션을 거친 전체 흐름 · CDC 끝-끝 지연 · 대조 누락 0(I5)은 M3, SC6 1부 · 2부(`K-SC6-1` · `K-SC6-3`)는 D-95대로 M5로 옮겼다(D-116).

### M3 새 엔진 + 동등성

새 앱. compose에서 두 앱으로 시험한다. 겹치는 EKS 단계: E3.
- [x] 러닝 DB 기록 · 조각 IDENTITY `START WITH 1000000` `BY DEFAULT` — 끝내기가 기록 · 조각 표를 만들 때 `running-db-extra.sql`에 넣는다(D-90)
- [ ] 러닝 DB → Kafka 두 번째 커넥터 · 슬롯을 test · 운영에 붙인다 — platform 「러닝 DB CDC」. dev · E2E에는 12-02부터 있다(`e2e_test/kafka/connectors/running-outbox.json`). 세션이 결과 아웃박스를 쓰기 시작하면 test부터
- [ ] 결과 리스너를 켜기 전 D-92 「켜기 전에 갖출 것」 중 M3로 옮긴 것(D-115) — 결과 크기 상한(12-09 정함 · 세션 검사와 E2E 커넥터는 됨, D-120 — test · 운영 러닝 DB 커넥터에 압축 · 요청 한도 두 줄), 시간 기준 신선도 경보(러닝 DB heartbeat 나이), 버려진 WAL 구간의 결과를 다시 내는 도구, 몇 분마다 최근 창 대조(아래 대조와 함께)
  - 12-09 신선도 경보 — 세션이 메인과 같은 게이지 `runiverse.cdc.heartbeat.age`를 러닝 DB `cdc_heartbeats`로 낸다(`application`으로 가름, 설정으로 켬). 알람은 앱별 두 줄(D-134). 운영은 세션 앱 계정 `SELECT` 권한 · 플래그 · Grafana 규칙(maintenance-checklist). E2E는 세션이 3분 미만 값을 내는 것을 본다 — SESSION 한 대 253개 중 222 통과 · 31 건너뜀 · 실패 0
- [x] 러닝 DB와 메인 사본의 대조 작업(D-51 · D-114) — consistency 「대조」. 돌릴 자리(「정하지 않은 것」 6)를 먼저 정한다. 세션이 기록을 쓰기 시작하는 끝내기와 함께, 결과 리스너를 운영에서 켜기 전에
  - 12-09 I5 최근 창 — 메인 · 세션이 같은 창의 기록 · 조각 · 구간 · 콤보 수를 1분마다 세어 `runiverse.running.reconcile.count`로 내고 알람이 차이를 본다(D-131). E2E는 유예 0초 · 주기 1초로 혼자 달리기를 끝낸 뒤 두 앱의 수가 같아지는 것을 본다. 대조 당겨 오기 · I2 · I3 · I4는 나중
- [x] 시작 — 방 확정으로 받은 행을 읽는다. 모르는 방이면 바로 `RUNNING_SESSION_UNAVAILABLE`(앱이 다시 보낸다, 당겨 오지 않는다 — D-98). 대기 입장도 같다
  - 12-08 1 · 2단계 — 시작 유스케이스(방 행 잠금 하나, 모르는 방 `RUNNING_SESSION_UNAVAILABLE`)와 세션 러닝 WS 골격(`HEALTH_CHECK` · `RUNNING_START` · WS 오류 변환기)을 넣었다. `RUNNING_STARTED`는 러닝 DB 값만 싣는다 — 순번 · 구간 · 거리 · 화면 상태 · 콤보는 0 · 빈 값, 사진 주소는 `null`
  - 12-08 3단계 앞 둘 — 세션 Redis 연결(D-117), 연결표 · 방 명부 · 방 채널 `running-session:room:*`(D-118 1) · `SUPERSEDE`. 갈아타기는 닫기 전에 연결표 · 명부에서 빼고, 통지보다 늦게 등록된 연결은 닫지 않는다(D-118 2 · 3). 방 채널 리스너 · 줄은 메인 구조 그대로다(D-87) — 지금은 작은 줄(`SUPERSEDE`)만 있다. compose에 두 번째 세션(`session2`, 8091, `multi` 프로필)을 두고 다중 인스턴스 E2E 197개 통과(같은 · 다른 인스턴스 갈아타기, 다른 인스턴스에 갔다 돌아오기)
  - 12-08 3단계 셋째 — 화면 상태(`running-session:track:{방}:{사용자}:status`, 메인과 같은 Lua 원자 변경 · TTL 7h)와 `RUNNING_PROGRESS_UPDATED` 알리기 — 시작은 RUNNING, 자기 연결이 빠질 때만 DISCONNECTED라 갈아타기로 닫힌 연결은 끊김을 퍼뜨리지 않는다(D-118 2). 스냅샷은 상태를 세션 Redis에서 읽는다(없으면 DISCONNECTED). 방 채널 큰 줄(진행)을 더했고 상태 저장소 지표 `runiverse.running.state.access`도 메인과 같은 이름으로 낸다(PREREG K-SC0-1). 상태 통지의 거리 · 페이스는 좌표가 들어오는 위치 단계 전까지 0 · `null`이다. 두 사람 방 E2E는 메인 매칭으로 방을 만들고 확정만 Kafka에 직접 넣는다(메인 확정은 모집 마감 예약에서만 나간다). 다중 인스턴스 E2E 201개 통과
  - 12-08 3단계 넷째 — 스냅샷 사진 주소를 사용자 자산 버킷 서명 주소(1시간)로 낸다. 사진 key가 없으면 `null`. 값 이름은 메인과 같다(`S3_REGION` · `S3_USER_ASSET_BUCKET`). 다중 인스턴스 E2E 201개 통과
  - 12-08 4단계 대기 입장 — 계약 `RUNNING_WAIT` → `RUNNING_WAITING`(D-119, api-spec 5-C). 방 행을 잠그지 않고 읽어 끝나지 않은 참가자 · 사진 서명 주소를 싣고, 상태를 바꾸지 않고 연결만 등록한다(시작 표시인 방 번호는 `RUNNING_START`만 새긴다). 다중 인스턴스 E2E 206개 통과 — 확정 뒤 대기 두 건 중 '대기 중 다른 인스턴스로 다시 붙기'는 넣었고, '다른 인스턴스에서 대기 입장 → READY 한 번'은 러닝 DB 예약 작업과 함께 넣는다(12-10 `SessionRunningScheduleE2eTest`에 넣음)
  - 12-08 5단계 첫째 좌표 받기 — `RUNNING_LOCATION_UPDATE`를 메인과 같은 흐름으로 받는다(일시정지 구간 검사 → 좌표 저장 → 누적 거리 → `RUNNING_PROGRESS_UPDATED`, 새 좌표가 오면 화면 상태 RUNNING). 좌표 · 누적 거리는 세션 Redis `running-session:track:{방}:{사용자}` 아래 메인과 같은 형식이다. 시작 표시가 없는 연결(대기 입장만 한 연결 포함)은 `RUNNING_NOT_STARTED`(D-119 3). 다시 붙기 스냅샷의 이어 쓸 번호 · 일시정지 구간 · 거리 · 페이스와 화면 상태 통지의 거리 · 페이스가 실제 값이 됐다. 콤보 · 목표 도달 자동 종료 · 일시정지/재개는 뒤 단계다. 다중 인스턴스 E2E 210개 통과(앱 한 대 188 통과 · 22 건너뜀)
  - 12-08 5단계 둘째 일시정지 · 재개 — `RUNNING_PAUSE` · `RUNNING_RESUME`을 메인과 같이 받아 화면 상태를 PAUSED · RUNNING으로 바꾸고 진행 통지로 알린다(ack 없음, data 안 봄, 시작 표시가 없으면 `RUNNING_NOT_STARTED`). 상태 변경 · 알리기는 3단계 셋째 것을 그대로 쓴다. 처음 보는 좌표가 멈춤을 풀고 재전송분만 온 배치는 그대로인 것도 E2E로 확인했다. 다중 인스턴스 E2E 214개 통과(앱 한 대 191 통과 · 23 건너뜀)
  - 12-08 5단계 셋째 콤보(러닝 중) — 메인 판정을 그대로 옮겼다. `RUNNING_START`에서 기준선(등록 → 화면 상태 → 콤보 → 스냅샷), 처음 보는 좌표가 든 배치마다 방 전체 판정(진행 통지 뒤), `RUNNING_PAUSE`는 콤보 일시정지 표시로 바로 끊는다. 상태는 세션 Redis `running-session:combo:{방}:dist|pair|seg`(옛 저장 형식 호환 없음), 알림은 방 채널 `COMBO`(큰 줄) → `RUNNING_COMBO_UPDATED`, 스냅샷 `comboPeers`도 실제 값이다. 종료 표시 · 이력 읽기 · 상태 삭제 · 러닝 DB 보관 · 방 콤보 이벤트는 끝내기 단계다. 두 사람 배치가 동시에 판정되면 그 배치에서는 붙지 않는다(다음 배치가 붙인다, 메인과 같다) — E2E는 한쪽 판정 뒤에 다른 쪽이 보낸다. 다중 인스턴스 E2E 218개 통과(앱 한 대 194 통과 · 24 건너뜀)
- [x] 확정 뒤 이탈 — 러닝 WS `RUNNING_LEAVE`(ack `RUNNING_LEFT`) · 뛰는 중 거절 `RUNNING_LEAVE_UNAVAILABLE` · 남은 사람에게 `RUNNING_MEMBERS_UPDATED`(방 채널로 인스턴스마다), 팀 평균 페이스는 앱이 `RoomInfo`로 다시 낸다(D-123). 결과는 14-3 아웃박스로 메인에 간다(D-112 8). E2E `SessionRunningLeaveE2eTest`(다중 인스턴스 포함) — 다중 인스턴스 E2E 237 통과 · 0 실패
- [x] 위치 · 콤보 — 지금 Redis 로직을 새 키 공간으로
- [x] 끝내기 — F1 구조(D-63, D-82): 임대 → 판정(필터 · 목표 판정) → 봉인(분석 · S3 원본 · 날씨) → 짧은 확정(기록 · 구간 · 아웃박스) → 커밋 뒤 ack (I1) — [runtime.md](runtime.md) 「끝내기」. 끝내기 단계 타이머로 `K-SC9-5`를 본다
  - 12-08 6단계 첫째 기록 표 — 러닝 DB에 `running_records` · `running_segments` · `running_splits`를 메인 엔티티와 같은 모양으로 두었다(메인의 내 기록 · 홈 공지 띠 인덱스는 빼고 방 · 사용자 유일 제약만). 기록 · 조각 번호는 `running-db-extra.sql`이 아직 그 아래일 때만 1,000,000으로 올린다(D-90, 몇 번 돌려도 같다) — E2E 러닝 DB에서 `BY DEFAULT` · 1,000,000 확인. 끝내기 순서(임대 → 판정 → 봉인 → 확정) · 결과 이벤트 · 목표 도달 자동 종료 · 콤보 마무리는 다음 단계다. `RUNNING_FINISHED`는 M3에서는 메인처럼 빈 data로 두고 내 결과는 M4 계약 변경 때 싣는다. 다중 인스턴스 E2E 218개 중 217 통과 — 실패 1건은 메인 엔진 `pingPongReconnectKeepsOnlyLatest`가 늦은 본인 DISCONNECTED를 먼저 받은 것(전부터 있던 흔들림), 그 클래스만 다시 돌려 16개 통과
  - 12-08 6단계 둘째 끝내기 본체 — `RUNNING_FINISH`를 메인과 같은 순서(임대 → 판정 → 봉인 → 확정)로 받는다. 세션 애그리거트가 방 + 참가자라 잠금은 방 하나다. 목표 미달 `forced=false`는 `RUNNING_GOAL_PENDING`(남은 거리), 확정은 기록(최소 100m · 60초 미만이면 기록 없이 상태만) → 참가자 종료(완주 `COMPLETED` · 미달 `EARLY_FINISH`, 두 사람 이상 매칭 방에서 80% 미만이면 방의 `early_finish_cooldown_seconds`로 쿨다운) → 마지막 러너면 방 닫기(기록이 있으면 `FINISHED`, 없으면 `CANCELLED`, 시작 안 한 JOINED는 예약 작업 단계가 닫는다). 커밋 뒤 트랙 삭제 · 화면 상태 FINISHED, 끝난 참가자가 다시 보내면 ack만 다시 준다. 원본 트랙은 새 환경값 `S3_GPS_TRACK_BUCKET`(배포 전 Parameter Store · IAM), 날씨는 JDK HTTP 클라이언트(2초). 결과 이벤트(14-3) · 목표 도달 자동 종료 · 콤보 마무리 · 보관(14-4) · 강제 종료는 다음 단계다. 다중 인스턴스 E2E 224개 — 204 통과 · 20 건너뜀(초대 · 알림의 시각 가정) · 실패 0
  - 12-09 6단계 셋째 참가자 결과 — 끝을 확정하는 트랜잭션에서 14-3을 아웃박스에 쓴다(기록 · 조각은 저장이 매긴 번호, 구간은 필드별 배열, 열린 방은 `IN_PROGRESS`). 계약 픽스처와 본문이 같다(단위 테스트). 크기는 D-120 — 쓰기 전 7MB 상한, E2E 러닝 DB 커넥터에 zstd · 요청 한도 8MB. 아웃박스 id는 uuid-creator(메인과 같다). 다시 보낸 끝내기는 결과를 다시 쓰지 않는다. E2E에서 세션 끝내기 → CDC → 메인 반영(참가 상태 · 쿨다운 Redis · 같은 번호의 기록 · 구간 수 · 마지막 결과로 방 FINISHED)을 본다. 방 콤보(14-4) · 목표 도달 자동 종료 · 강제 종료 · 이탈 · 노쇼 결과는 뒤 단계다. 다중 인스턴스 E2E 225개 통과(건너뜀 0)
  - 12-09 6단계 넷째 목표 도달 자동 종료 — 위치 배치마다 누적이 목표 이상이면 확정 거리로 다시 재서 닿을 때만 끝낸다(`GOAL_REACHED`, 메인 `UpdateRunningFinishJudge`와 같다). 진행 통지 · 콤보 판정 뒤 맨 마지막이고, 끝나면 그 배치의 응답이 `RUNNING_FINISHED`다. 미달이면 아무것도 보내지 않고 다음 배치가 다시 본다. 혼자 달리기는 목표가 없어 사용자가 끝낸다. 결과는 6-3 경로로 메인에 간다. 다중 인스턴스 E2E 226개 통과(건너뜀 0)
  - 12-09 6단계 다섯째 콤보 마무리 · 보관 — 방이 열린 채 한 사람이 끝나면 그 사람 콤보에 종료 표시를 단다(실패해도 확정은 그대로, ERROR 로그). 방이 `FINISHED`로 닫히면 커밋 뒤 Redis 콤보(끊긴 구간 + 이어지던 관계를 쌓인 시각에서 닫은 구간)를 러닝 DB `running_combos`로 옮기고 같은 트랜잭션에서 14-4를 아웃박스에 쓴다 — 콤보가 없어도 빈 배열로 한 번. `CANCELLED`는 보내지 않고 Redis 상태만 지운다. 보관 실패는 메인과 같게 ERROR 로그 · 재시도 없음(D-121). 러닝 DB `running_combos`는 메인과 같은 모양에서 두 번째 사용자 인덱스만 뺐고 번호는 `running_combo_seq` — test · 운영은 손 DDL. 계약 픽스처와 본문이 같다(단위 테스트). E2E에서 두 사람 콤보 → 둘 다 끝냄 → 러닝 DB와 메인 사본이 같은 행(시각은 계약대로 초 단위)임을 본다. 다중 인스턴스 E2E 227개 — 226 통과 · 실패 1(새 보관 테스트가 밀리초까지 비교, 초 단위로 고친 뒤 그 클래스 5개 통과)
- [x] 러닝 DB 예약 작업(행 점유 — `RUNNING_READY` · `RUNNING_START` · `RUNNING_FORCE_FINISH`) · 혼자 달리기 청소기 · 밀린 작업 훑기 (D-29 · D-99)
  - 12-09 7단계 첫째 예약 실행 — 메인 구조 그대로(행 잠금 + `is_sent` · 실행 시각 확인, 끝나지 않으면 새 행으로 다시 걸기, 커밋 뒤 타이머 · 세션 Redis 채널 `running-session:schedule:job` 전파, 부팅 복구)에 30초마다 시각 + 30초가 지난 미실행 예약을 다시 돌리는 훑기를 더했다(D-122). 처음 예약은 '없을 때만 넣기'에 RETURNING으로 번호를 받아 타이머를 건다
  - 12-09 7단계 둘째 시작 · 곧 시작 — `RUNNING_START` 예약은 `MATCHED` 방만 `STARTED`로 올린다(참가자는 그대로). `RUNNING_READY` 예약은 방 채널로 한 번 내고 인스턴스마다 대기 입장 연결에 러닝 WS `RUNNING_READY`(SSE와 같은 data, `startsInMs`는 보내는 순간 기준)를 보낸다(D-122, api-spec 5-C). E2E에서 대기 입장한 두 사람(다른 인스턴스 포함)이 통지를 받고 시작 시각 뒤 방만 `STARTED`인 것을 본다. 강제 종료 실행기 · 혼자 달리기 청소기는 다음이다. 다중 인스턴스 E2E 229개 통과(건너뜀 0)
  - 12-09 7단계 셋째 강제 종료 — `RUNNING_FORCE_FINISH` 알람이 잠금 없이 보고, 노쇼가 남았거나 아무도 뛰지 않는 열린 방이면 영속성 컨텍스트를 비우고 방을 잠가 노쇼(`NO_SHOW`)로 끝내고 결과를 보낸다(아무도 뛰지 않으면 방을 먼저 닫아 그 상태를 싣는다). 뛰던 사람이 남으면 1분 뒤로 다시 걸고 커밋 뒤 워커(`forceFinishExecutor`)가 끝내기(forced=true)로 확정한다, 상한 강제 종료 + 7시간(D-83). 마지막 러너의 끝내기가 `JOINED`를 남기고 방을 닫으면 커밋 뒤 같은 정리를 바로 돌린다. E2E에서 강제 종료 시각에 노쇼 · 러너가 끝나 방이 `FINISHED`로 닫혀 메인에 반영되는 것과, 마지막 러너 직후 노쇼가 바로 끝나는 것을 본다. 혼자 달리기 청소기는 다음이다. 다중 인스턴스 E2E 231개 통과(건너뜀 0)
  - 12-09 7단계 넷째 혼자 달리기 청소기 — 1분마다 시작 + 6시간을 넘기고 닫히지 않은 혼자 달리기 방을 찾아 방마다 강제 종료 정리를 돌린다(D-122). D-122는 `RUNNING`만 적었지만 시작하지 않은 혼자 달리기(`JOINED`)도 확정 뒤 나갈 길이 없어 다음 러닝이 막히므로 함께 닫는다(제재 없는 노쇼, 방 `CANCELLED`). E2E에서 뛰던 혼자 달리기는 완주 · `FINISHED`, 시작하지 않은 것은 노쇼 · `CANCELLED`로 닫혀 메인에 반영되는 것을 본다. 다중 인스턴스 E2E 233개 통과(건너뜀 0)
- [x] 대기방 채팅을 시작 시각에 닫는다 — 메인 사본은 `STARTED`를 모르므로 `MATCHED`이고 지금 ≥ 시작 시각이면 닫힌 것으로 본다(「채팅」)
  - 12-09 `RoomChatAccessPolicy`가 `MATCHED`면 시작 시각까지만 연다(보내기 · 목록 · 수정 · 삭제 모두 409 `ROOM_CHAT_CLOSED`). 엔진과 상관없이 본다 — 옛 엔진도 그 시각에 `STARTED`로 넘어가 결과가 같다. `MATCHING`은 시작 시각이 지나도 상태대로 둔다(마감이 빠진 방은 D-99에서 정하지 않음). E2E는 `MATCHED` 방의 시작 시각을 1분 전으로 옮겨 409를 본다
- [x] 메인 러닝 예약을 세션 방에서 거두기(D-135, D-99를 바꿈) — 방 만들 때 거는 것은 그대로 두고, 마감 트랜잭션에서 엔진 스위치를 한 번만 보아 세션이면 `RUNNING_READY` · `RUNNING_START` · `RUNNING_FORCE_FINISH`를 거둔다. 마감 누락 점검 · 'MATCHING인데 마감 + 30초' 알람(D-71)을 같이 넣는다
  - 12-09 배포 ① 코드 — 마감 때 스위치를 한 번 읽는다(마감 때 거는 것은 12-10에 뺐다). 밀린 예약 다시 돌리기(30초 주기, grace 30초, 같은 행 5번 실패면 멈춤 · `failed_attempts`), 게이지 `runiverse.scheduling.jobs.stuck` · `runiverse.match.close.overdue`와 알람(D-128). 운영 손 DDL(`failed_attempts`)이 앱보다 먼저다(maintenance-checklist)
  - **12-10 배포는 한 번이다(D-135)** — 만들 때 거는 셋을 빼지 않으므로 나누지 않는다. 세션이면 마감이 셋을 실행됨으로 적고(방 확정을 썼을 때만), 옛 엔진이면 그대로 돈다. E2E는 `ScheduledJobRedriveE2eTest`(세션: 셋만 거둠 · 시각이 지나도 돌지 않음 · 마감이 빠진 방 정리, 옛 엔진: 시작 · 강제 종료가 그대로 돎). 로컬 결과(257개 중 실패 0): SESSION 한 대 건너뜀 32 · 두 대 4, LEGACY 한 대 93 · 두 대 77
  - **엔진 스위치는 메인 DB 설정 행(D-102)** — 마감 · 혼자 달리기 생성 · 탈퇴 분기 트랜잭션에서 읽는다
  - **밀린 예약 다시 돌리기(같은 PR)** — 메인 주기 작업이 `is_sent = false`이고 `execute_at < 지금 − 30초`인 행을 `RunScheduledJobUsecase`로 다시 부른다(행 잠금 + `markSent`라 모든 인스턴스에서 돌아도 한 번). 같은 행이 N번 실패하면 알람을 내고 멈춘다. 'MATCHING인데 마감 + 30초 지남' 지표를 둔다. 마감이 빠진 방은 지금처럼 메인 강제 종료가 정리한다(D-135)
  - **남은 것(정하지 않음)** — 세션에서 뛰는 사람의 내 상태(2-2)가 `READY`로 나온다. 메인 방이 `MATCHED`로 남아서다(D-99 ②로 해도 같다). 시각으로 판정할지 정한다
- [x] 넘기기 지연 알람(D-101) — 메인 커넥터 heartbeat 나이, 세션 컨슈머의 `{env}.running-room.confirmed` 지연(시간 기준), 세션 inbox 보관 1건 이상(즉시). metrics-convention 「알람」 표에 먼저 적는다
  - 12-09 메인 heartbeat 나이 게이지 `runiverse.cdc.heartbeat.age`(설정으로 켬), 세션 방 확정 받기 지연 타이머 `runiverse.running.room.confirmed.lag` + Kafka 클라이언트 건수 지연, inbox 보관은 기존 ARCHIVED 알람(D-129). 운영은 앱 계정 `SELECT` 권한 · 플래그 · Grafana 규칙(maintenance-checklist)
- [x] 탈퇴 정리 요청을 받으면 모든 인스턴스의 소켓을 세션 Redis 채널로 닫는다 (D-89) — 방 채널 `ACCOUNT_CLOSE`, 빼고 닫아 끊김이 퍼지지 않는다(D-124)
- [x] 탈퇴 saga (D-89 · D-93) — 메인: `saga_instances` · 다시 보내기 주기 작업(1 · 2 · 4 · 8 · 16분, 그 뒤 30분) · `DELETING` 1시간 알람 · 정리 완료 inbox · 넘긴 자리가 남으면 삭제 미루기. 세션: 정리 요청 inbox(같은 `saga_id`도 다시 정리, 정산한 참가자는 건너뜀) · 정리 완료 아웃박스 — consistency 「계정 탈퇴 saga」. 12-09: 세션 쪽(D-124) · 메인 접수(D-125) · 메인 정리 완료 받기와 삭제 · 미루기(D-126, 전용 설정 `kafka.consumer.account-cleanup.enabled` 기본 꺼짐, 넘기면 보관)까지 넣었다 — E2E는 세션 엔진 탈퇴가 정리 완료를 거쳐 지워지는 것을 본다(`SessionAccountDeletionE2eTest`). 메인 옛 러닝 소켓으로 뛰다 탈퇴하는 E2E 둘은 세션 엔진 E2E에서 성립하지 않아 뺐다(옛 엔진 탈퇴는 단위 · 통합이 본다). 다시 보내기 주기 작업 · 멈춘 탈퇴 게이지(D-127)도 넣었다 — E2E는 기준 5초 · 주기 1초로 줄여, 다시 보낼 시각이 지난 saga가 같은 saga로 다시 보내져 끝나는 것과 방을 열자마자 탈퇴해도 결국 지워지는 것을 본다. 남은 것: Grafana 알람 규칙(운영 배포 때)
  - 12-09 세션 쪽 — 정리 요청(14-5)을 받아 시작 전 참가는 확정 뒤 이탈과 같이, 뛰는 참가는 끝내기와 같은 길로 정산하고(끝난 이유 `ACCOUNT_DELETION`, 쿨다운 없음) 그 트랜잭션에 정리 완료(14-6)를 쓴다. 참가가 둘이면 시작이 이른 하나만, inbox는 처리 전에 따로 기록한다(D-124). 계약 픽스처 `account-cleanup.*`. E2E `SessionAccountCleanupE2eTest`는 14-5를 Kafka에 직접 넣고 러닝 DB 아웃박스 · 연결 닫힘(다른 인스턴스 포함)을 본다 — 다중 인스턴스 E2E 241 통과 · 0 실패. 메인 쪽은 정리 완료 받기 · 삭제 미루기 · 다시 보내기 · 1시간 알람이 남았다
  - 12-09 메인 접수 — 엔진이 `SESSION`이면 12-4가 모집 중 신청만 닫고 진행표 `saga_instances`(정리 대기) · 정리 요청(14-5)을 쓴 뒤 토큰을 막는다(응답 `204` 그대로). 처리 중이면 로그인 · 소셜 재가입 · 재발급 · 자리 네 길이 `403 ACCOUNT_DELETION_IN_PROGRESS`(D-125). 손 DDL은 maintenance-checklist. 기존 탈퇴 E2E는 엔진이 `SESSION`이라 계정 삭제가 정리 완료 받기 뒤로 밀려, E2E는 그 단계와 함께 돌린다
- [x] 골든 트랙 동등성 테스트
  - 12-09 공유 픽스처 `contracts/golden-tracks/`(합성 9개 — 일시정지 · 튐 · 정확도 · 관측 빈칸 · 정지 · 목표 초과 · 고도 없음 · 최소 거리 미달)를 두 앱이 각자 돌려 같은 기대값과 견준다 — 두 앱 9/9 통과, 차이 0. 복사본 검사 CI 관문, 익명화 스크립트(D-132). 남은 것: 익명화한 실제 트랙을 운영 S3에서 내려받아 더하기(사람)
- [x] E2E를 두 구성(메인 하나 · compose 두 앱)으로, 두 구성 모두 `MultiInstanceE2eTest`
  - 12-09 `E2E_ENGINE=LEGACY`(지금 운영 모양 — 세션 앱 없음, 러닝 WS도 메인, 스위치 LEGACY) · `SESSION`(기본). 한 구성 테스트는 `@SessionEngineOnly` · `@LegacyEngineOnly`, CI는 두 구성 matrix(D-133). 로컬 결과(252개 중): LEGACY 한 대 실패 0 · 건너뜀 89, 두 대 실패 0 · 건너뜀 73 / SESSION 한 대 실패 0 · 건너뜀 31, 두 대 실패 0 · 건너뜀 3. 대조 · heartbeat 게이지 E2E가 메인 두 인스턴스를 더해 읽던 것도 고쳤다
- [x] WS 오류 변환기(M1에서 옮김) · 경계 검사 규칙 6(동기 호출 허용 목록)
  - 12-09 WS 오류 변환기는 12-08 세션 WS 골격과 함께 들어가 있었다(`RunningWebSocketErrorCode` · `ErrorPayload`, 코드 · 문구는 메인과 같다). 규칙 6은 `check_sync_calls.py`를 CI 관문으로 넣었다(D-130, 「경계 검사」)
- [x] E2E가 직접 보는 컨테이너 · 로그 · DB · Redis를 서비스별로 나눈다 — 지금 `E2eTestSupport`는 메인 컨테이너 로그(인증 메일 코드)와 메인 Postgres · Redis를 직접 본다. 러닝 쪽 확인은 세션의 것을 보게 바꾼다 (12-02, 사용자)
  - 12-09 조사해 보니 잘못 보는 곳은 없었다 — 세션 E2E가 메인 Redis를 보는 곳(쿨다운)은 쿨다운이 메인 것이고, 메인 DB는 메인 사본 확인, 러닝 DB는 따로 본다. 이름만 서비스를 드러내게 바꿨다(`queryMainDb` · `executeMainDb` · `awaitMainDb` · `queryRunningDb` · `awaitRunningDb` · `mainRedisCommand` · `mainContainerLogs`). 세션 Redis · 로그 헬퍼는 쓸 테스트가 생길 때 넣는다. 지원 클래스를 서비스별로 쪼개는 것은 별도 저장소로 옮길 때(M6)
- [x] 경로 프록시의 러닝 WS(20번 규칙)를 세션으로 돌린다 — 메인 엔진 스위치와 함께
  - 12-09 E2E 프록시(`e2e_test/proxy/nginx.conf`)의 러닝 WS를 세션으로 돌렸다(E2E 엔진 스위치는 이미 `SESSION`). 세션 WS E2E는 앱처럼 프록시로 붙어 이 규칙도 함께 본다 — 인스턴스를 고르는 다중 인스턴스 검사만 세션 포트에 바로 붙고, 다중 인스턴스 검사의 첫 메인 인스턴스도 프록시 대신 메인 포트(8080)다. 옛 엔진 WS E2E(솔로 · 시작 뒤 취소 · 기록 카드용 솔로 기록 · 구버전 WS 403)는 메인 포트에 바로 붙어 M8까지 옛 엔진 회귀를 본다. 세션 핸드셰이크는 최소 버전을 보지 않는다(D-117). 운영 ALB 규칙은 M7

**나가는 조건** — 두 구성의 E2E와 다중 인스턴스 실행 통과. 골든 트랙 차이 0. 진짜 CDC로 전체 흐름(매칭 → 확정 → 시작 → 끝내기 → 결과 → 6-1 · 7-1 · 9-2 카드)이 통과하고, CDC 끝-끝 지연 지표(메인 → 세션 · 세션 → 메인)가 나오고, 대조 누락 0(I5) — M2에서 옮겼다(D-116). 다중 인스턴스 E2E에 확정 뒤 대기 두 건을 둔다 — '다른 인스턴스에서 대기 입장 → READY 한 번', '대기 중 다른 인스턴스로 다시 붙기 → 옛 소켓 닫힘 · 가짜 DISCONNECTED 0'(runtime 「다중 인스턴스」).
- 12-10 E2E 몫 — 전체 흐름 `SessionRunningFullFlowE2eTest`: 메인 마감(밀린 예약 다시 돌리기) → 메인 커넥터 CDC → 세션 대기 · 곧 시작 · 시작 · 콤보 · 끝내기 → 러닝 DB 커넥터 CDC → 메인 반영 → 6-1 · 6-2 · 7-1 → 9-1 · 9-2 카드를 한 테스트로 보고, CDC 끝-끝 지연 지표 두 방향(세션 방 확정 받기 · 메인 결과 · 콤보 반영)과 대조 네 kind가 같아지는 것까지 본다. 콤보 보관 테스트도 대조 네 kind를 본다(콤보 불일치 진단은 자연키). 확정 뒤 대기 두 건은 모두 다중 인스턴스 E2E에 있다 — 'READY 한 번'(`SessionRunningScheduleE2eTest`, STARTED 뒤 두 번째 통지 · 닫힘 없음), '다시 붙기'(`SessionRunningWaitE2eTest`). 로컬 결과(254개 중): SESSION 한 대 실패 0 · 건너뜀 31, 두 대 실패 0 · 건너뜀 23, LEGACY 한 대 실패 0 · 건너뜀 111 — 두 대 · LEGACY의 건너뜀 20개는 자정 직전 실행이라 초대 · 알림 테스트의 시각 가정이 뺐다. LEGACY 두 대는 12-09(D-133) 뒤 다시 돌리지 않았다 — 그 뒤 바뀐 것은 세션 전용 테스트와 E2E 지원 클래스의 헬퍼다. 나가는 조건의 E2E 몫은 갖췄다. M3 목록에 남은 것은 러닝 DB 커넥터 test · 운영(사람, 압축 · 요청 한도 포함), 버려진 WAL 구간 다시 내기 도구(절차 정하지 않음, cdc 「정하지 않은 것」 2)

### M4 앱 변경 출시 + 최소 버전 (운영 카나리 없음, D-78)

앱 · 운영 ALB. 서버 작업과 나란히 일찍 시작한다(스토어 심사).
- [x] 확정 뒤 대기 · 이탈 · 카운트다운(D-73), 끝내기 응답의 내 결과(다시 보낸 ack 포함) · 6-1 '달리는 중' · 결과 반영 알림(D-92 · D-94), 탈퇴 '접수됨'(D-89)을 담은 앱을 iOS · 안드로이드 모두 낸다 — 계약은 M3 전에 api-spec에 먼저 적는다 — 12-12 앱 1.6.0(프론트 PR #337 · 릴리스 #338) 두 스토어 심사 통과, 운영 서버에 붙여 실기기 확인
- [x] 확정 직후 대기 입장 · 시작에 `RUNNING_SESSION_UNAVAILABLE`을 받으면 잠시 뒤 다시 보낸다(D-98) — 12-12 앱 1.6.0(프론트 PR #337). 대기 입장은 포기하지 않는다
- [x] ~~`RUNNING_WAIT`에 `UNSUPPORTED_MESSAGE_TYPE`이 오면 옛 서버로 보고 매칭 SSE 대기로 돌아간다(D-119 5)~~ — 버림(D-138). 1.6.0은 세션만 쓰고, 출발할 때 대기 연결을 닫은 뒤 러닝 연결로 `RUNNING_START`를 보낸다
- [x] 확정 뒤 이탈 · 혼자 달리기 시작 전 취소는 `RUNNING_LEAVE`, 끝낸 직후 결과는 내 줄이 넘어올 때까지 다시 받는다(D-138 4) — 12-12 앱 1.6.0
- [ ] '참가자 프로필 바뀜' WS 메시지(더하기) — 같이 뛰는 사람의 닉네임 · 사진 변경을 화면에 바로 보인다(D-97)
- [x] M7 전에 최소 버전을 그 버전으로 올리고 ALB 차단을 건다(D-74) — 바뀜(D-138): 12-12 전환 뒤에 IOS · ANDROID 최소 버전을 1.6.0으로 올렸다(1.5.1 요청은 `403 APP_UPDATE_REQUIRED` 확인). ALB 차단은 걸지 않았다 — 옛 앱과 1.6.0이 같은 경로를 써서 경로로 가를 수 없고, 메인 API는 버전 헤더로 거절한다. 세션 WS는 버전을 보지 않는다(D-117 3)

**나가는 조건** — 두 플랫폼 새 버전이 스토어에 있고, 최소 버전이 올라갔다.

### M5 별도 프로세스 검증 (B2, test)

test만. 겹치는 EKS 단계: E5.
- [ ] test Kafka에 세션 분리 토픽 · 계정 · 권한을 한 번에 만든다(12-08 사용자 결정) — 분리가 끝나 스위치만 바꾸면 도는 상태에서, **이 브랜치의 메인을 test에 배포하기 전에** 만든다. 토픽 `{env}.running-room.confirmed` · `{env}.user.changed` · `{env}.running-room.result` · `{env}.account-cleanup.requested` · `{env}.account-cleanup.completed`, 세션 계정 `{env}.running-session-service`와 그룹, ACL은 platform 「새 이름」. 순서: 토픽 · 권한 → 배포(스위치는 `LEGACY`) → 엔진 스위치 `SESSION`(`MATCHED` · `STARTED` 방 0, D-135) — `user.changed`는 스위치와 상관없이 메인이 바로 쓰므로 배포보다 먼저다(D-116)
- [ ] 새 앱 이미지를 test 서버 compose에 두 번째 앱으로 올린다(test에는 EKS가 없다, D-75) — 「앱 모양」, 러닝 DB · 세션 Redis 자리는 platform 「test 환경」
- [ ] 세션의 사진 서명 준비 — 세션 Parameter Store 경로에 `S3_REGION` · `S3_USER_ASSET_BUCKET`, 세션 역할에 user-assets `profiles/*` 읽기(`s3:GetObject`, D-97). 읽기 권한이 없어도 서명은 만들어지고 앱이 사진을 열 때 403이 나므로, 배포 뒤 사진 주소를 한 번 열어 본다
- [ ] 시드가 넘기기 이벤트를 내게 한다 — 지금 `load_test/sql/seed.sql`은 `MATCHED` 방을 바로 넣는다
- [ ] 핵심 시나리오 SC1–SC7 — 'A′ vs B0 · B2' 장, 탈퇴 saga(SC7) 포함

**나가는 조건** — `K-SC1-*` ~ `K-SC7-*` 결과가 RESULTS에, 판정이 verification 「판정과 결과」에 있다. 나누는 것은 정했으므로(D-47, D-88) 가부 관문이 아니라 증거다 — 기준을 넘지 못한 근거는 판정 단어를 바꾼다.

### M6 별도 저장소로 옮기기

`정함 (D-62, D-78)` — 별도 저장소는 `정함 (D-47)`.
- [ ] 다시 붙기 빠른 길(runtime 「시작 · 재연결」) — 측정(M5) 뒤에 세션에 넣는다(D-118 4)
- [x] 새 저장소로 이력을 남겨 폴더를 옮긴다 — 12-11: `runiverse-running-session-backend`, `git subtree split`(D-137)
- [x] 양쪽 계약 테스트를 건다 — 12-11: 버전 붙은 산출물 대신 `contracts/`를 두 저장소에 복사한다(D-137)
- [x] 서비스별 이미지 · ECR · Parameter Store 경로 · CI(테스트 도는 prod 빌드) — 12-11: 새 저장소 `main` 머지가 테스트 → 이미지 → EKS 배포까지 한다
- [x] ~~러닝 DB Flyway (D-56)~~ — 버림, 손 SQL 그대로(D-103)
- [x] 메인 저장소의 E2E compose는 새 저장소 이미지를 받아 쓴다 — 12-11: `E2E_SESSION_IMAGE` 기본값이 GHCR의 `running-session-service:latest`다. 메인 ↔ 세션이 이어지는 E2E는 메인 저장소에 남는다
- [ ] [README.md](README.md) 「저장소를 나눌 때」 — runtime.md · erd 러닝 DB 장 옮기기, 결정 기록 `RS-D-01`

**나가는 조건** — 새 저장소 CI(단위 · E2E) 통과. 메인 저장소 compose가 새 저장소 이미지로 두 앱 E2E를 통과한다. 양쪽 계약 테스트 통과.

### M7 운영 추출

운영, 새 저장소 배포물. 겹치는 EKS 단계: E5.
- [x] ~~선행 — M4(최소 버전 상향) 끝, M5 결과가 RESULTS에, test에서 전환 · 되돌리기를 한 번씩 연습했다~~ — 바뀜(D-138): 전환을 앱 출시보다 먼저 했고 test 연습은 하지 않았다
- [x] 세션 자리 — EKS 워크로드 `running-session`, 대상 그룹 `tg-runiverse-session-eks`(TargetGroupBinding) — 12-12
- [x] 켜기 전 — 메인 결과 · 탈퇴 정리 완료 리스너(Parameter Store · EKS Secret, 탈퇴 완료 그룹 READ 권한 추가), 세션 `KAFKA_CONSUMER_ENABLED=true`, 남은 혼자 달리기 `STARTED` 28개를 강제 종료 예약으로 닫음(D-138 5) — 12-12
- [x] 전환 — 12-12 22:10, 진행 중 방 0 · 다음 마감 6일 뒤에서 ALB 규칙(우선순위 5, `/api/v1/ws/running` → 세션) 뒤 엔진 스위치 `SESSION`. 운영 스모크 통과(혼자 달리기 결과가 1.3초 뒤 메인에 반영, 탈퇴 saga 완료)
- [x] 내부 경로 404 규칙 (architecture 「공개 경로」) — 12-13 운영 ALB 443 리스너 우선순위 4, `/api/v1/internal` · `/api/v1/internal/*` → 404 고정 응답. 지금 두 앱에 `/internal` 경로는 없어 예방용이다
- [x] 최소 버전 1.6.0(IOS · ANDROID) — 12-12 앱 심사 통과 뒤(M4)

**나가는 조건** — 2–4주. 슬롯 시간에 양쪽 각각 독립 배포 2번 이상, 서로 영향 0(끊김 · 끝내기 실패). 잃은 러닝 0, 대조 누락 0(I5).

### M8 옛 엔진 삭제

메인 저장소.
- [x] 옛 엔진 목록의 파일을 지운다 — 12-13, 219개(D-140). 쓰던 테스트 · 가짜 구현도 함께 지웠다
- [x] 공유 클래스를 줄인다 — `RunningRoom`의 러닝 메서드, `RunningPersistenceAdapter`의 러닝 포트, 끝내기만 쓰던 사용자 포트 (12-13). 사용자 포트 `LoadUserWeightPort`는 방 확정이 써서 남겼다
- [x] 메인 엔진 스위치를 지운다(세션만 남는다) — 12-13 코드 · 엔티티 · E2E 두 구성(D-133) · CI matrix. 표 DROP은 손 SQL(maintenance-checklist, D-140 5)
- [ ] ~~메인 `running_records` · `running_segments`의 IDENTITY를 지우고(`DROP IDENTITY`) 사본 전용 엔티티와 합친다 (D-90)~~ — 하지 않는다(D-140 3, 운영 DB가 없어 검증할 곳이 없다)
- [x] 얽힌 파일 줄이기 (12-13 — 아래 항목. `RunningRecordPersistenceAdapter`의 IDENTITY 합치기와 `StartRunningRoomHandler` 알람 선행은 위 D-90 · D-140 6을 따랐다) — 12-02 점검(옛 엔진 목록을 만들며 찾은 것). 줄 번호는 그날 코드 기준
  - DeleteAccountHandler — SettleRunningForAccountDeletionCommand·Usecase import와 호출, RunningTrackUnavailable·RunningFinishInProgress catch(:7-10, :35, :54-56)를 saga로 바꾸면서 같은 PR에서 걷어낸다. 공존 기간의 엔진 스위치 분기는 이 기존 파일 안에 둔다
  - RunningPersistenceAdapter — implements에서 ExistsRunningPlayerPort·LoadRoomPlayerPort·LockRunningPlayerPort·LockRunningRoomPort·UpdateRunningPlayerPort·UpdateRunningRoomPort를 뺀다. lockById·update·lockActive는 매칭 포트용으로 남기고, lockInRoom·load는 매칭 쪽 새 포트로 옮겼으면 남긴다
  - RunningRecordPersistenceAdapter — implements에서 CreateRunningRecordPort·ExistsRunningRecordPort·LoadRecordedRoutesPort를 빼고 create()·existsInRoom()·loadRoutes()를 지운다. M8의 IDENTITY 제거·사본 전용 엔티티 합치기(D-90)와 같은 PR
  - MatchCooldownRedisAdapter — implements StartMatchCooldownPort만 지운다. start·until·match:cooldown 키는 남는다
  - RunningChannelConfig — runningRoomChannelContainer(:34-40), runningRoomListenerExecutor·runningRoomControlExecutor(:44-58), executor 헬퍼(:60-73), QUEUE 게이지 상수(:18)를 지운다. @Primary runningChannelContainer(:22-29)는 남긴다. migration.md M8 항목에 이 클래스와 MatchCooldownRedisAdapter가 없으니 더한다
  - ErrorCode — sealed permits에서 RunningComboErrorCode를 뺀다(ErrorCode.java:5). 콤보 도메인을 목록에 둘 때만
  - AsyncConfig — forceFinishExecutor 빈(:108-129)과 FORCE_FINISH_* 상수(:20-22)를 지운다. pushExecutor 등은 남는다
  - RunningErrorCode — ROOM_NOT_FOUND·INVALID_ROOM_STATE·RUNNING_SESSION_UNAVAILABLE·RUNNING_TRACK_UNAVAILABLE·PAUSE_SEGMENT_DECREASED(:11-19)를 지운다. 같은 PR에서 GlobalExceptionHandler.toStatus의 case(:324-330)와 ErrorExposurePolicy.java:58 주석도 지운다. switch가 빠짐없이 가르므로 함께 지워야 컴파일된다
  - RedisKey — RUNNING_TRACK·RUNNING_COMBO·RUNNING_FINISH_LEASE(:9-11)를 지운다
  - S3Properties — gpsTrackBucket(:15, @NotBlank), storage.s3.gps-track-bucket(application.properties:295), 환경변수 S3_GPS_TRACK_BUCKET을 같은 PR에서 지운다. 필드만 남기고 키를 먼저 지우면 기동이 실패한다
  - ScheduledJobType·ScheduledJobJpaEntity — RUNNING_READY·RUNNING_START·RUNNING_FORCE_FINISH 상수, CHECK(:35-37), 손 DDL의 CHECK(저장소 밖)를 정리한다. 실행기 `RunningReadyExecutor`도 같은 PR에서 지운다. 순서는 배포 둘이다(D-135) — (가) 방 만들 때 거는 셋을 뺀다(마감 때 거두기는 남긴다) → 그전에 만든 방이 모두 닫혀 미발송 행 0인지 확인(취소된 방에 남은 행은 SQL로 실행됨 표시) → (나) 거두기·실행기·상수·CHECK를 한 PR에서. 한 번에 빼면 옛 인스턴스가 만든 방을 새 인스턴스가 거두지 않고 마감한다. 남은 행이 있으면 executorOf가 IllegalStateException을 던진다(RunScheduledJobHandler.java:84-91)
  - RunningFinishProperties — penalty-distance-ratio·min-distance-meters·min-duration-seconds·elevation-noise-threshold-meters 필드와 키(application.properties:112-119)를 줄인다. split-distance-meters는 6-2가 써서 남긴다. cooldown(:120)은 남긴다 — 방 확정(14-1)이 쿨다운 길이를 싣는다
  - UserPersistenceAdapter·LoadUserWeightPort — 남긴다. 마감이 방 확정(14-1)에 몸무게를 실을 때 쓴다(D-97)
  - RunningRoom(domain) — 러닝 메서드 start·rejoin·finishSession·finish·cancel을 줄인다(migration.md 「지금 얽힌 곳」·M8, 문서 )
  - StartRunningRoomHandler의 '모집 마감 누락' ERROR(:47-48)가 지금 마감 실패를 잡는 유일한 곳이다. 지우기 전에 메인에 D-71 「마감 실패 점검」 알람이 있어야 한다
  - resources/scripts/release_finish_lease.lua — FinishLeaseRedisAdapter와 함께 지운다. consume_verification_attempt.lua는 남긴다
  - application.properties 엔진 키 지우기 — websocket.*(72-74), running-websocket.*(76-77), running-track-filter.*(90-101), running-combo.*(104-108), running-track.ttl(124), running-room-listener.*(128-131), running-finish-lease.ttl(134), running-force-finish.*(136-137), running-state.slow-threshold(140), weather.*(149-156)
- [x] import로 잡히지 않는 연결 (12-13) — 경계 검사 3이 못 보는 것. 지울 때 함께 정리한다
  - 빈 이름 — @Qualifier("forceFinishExecutor") ForceFinishRunnerDispatcher.java:25(목록) ↔ 남는 AsyncConfig.java:108-110 빈
  - 빈 이름 — @Qualifier("runningRoomChannelContainer") RunningRoomSubscriber.java:21, runningRoomListenerExecutor·runningRoomControlExecutor RunningRoomListener.java:40-41(목록) ↔ 남는 RunningChannelConfig.java:34-58 빈
  - 같은 패키지 단순 이름 — RunningChannelConfig.java:45,47,54,56,60,67이 import 없이 RunningRoomListenerProperties·RunningRoomLane·RunningRoomMessageDropHandler를 쓴다
  - sealed permits — ErrorCode.java:5가 RunningComboErrorCode를 같은 패키지 이름으로 가리킨다
  - enum 상수와 예약 — ScheduledJobType.RUNNING_START·RUNNING_FORCE_FINISH를 남는 MatchRoomAssigner.java:118-122·OpenInviteRoomHandler.java:73-75가 걸고, 목록의 RunningStartExecutor·RunningForceFinishExecutor가 ScheduledJobExecutor로 받는다. 연결은 List 주입과 executorOf(RunScheduledJobHandler.java:84-91)뿐이다
  - DB CHECK — ScheduledJobJpaEntity.java:35-37의 job_type CHECK와 운영 손 DDL (저장소 안 SQL에는 없음, 손 DDL은 )
  - 오류 코드 — RunningErrorCode의 엔진 상수 5개(:11-19)와 GlobalExceptionHandler.toStatus case(:324-330), ErrorExposurePolicy.java:58 주석. 앱은 코드 문자열(ROOM_NOT_FOUND 등)을 WS ERROR로 받는다
  - Redis 키·채널 문자열 — RedisKey.RUNNING_TRACK·RUNNING_COMBO·RUNNING_FINISH_LEASE(:9-11, running:track·running:combo·running:finish-lease), 방 채널 running:room:(RunningChannel.java:8). match:* 접두어와 겹치지 않는다
  - Lua 리소스 — scripts/release_finish_lease.lua를 FinishLeaseRedisAdapter.java:60이 ClassPathResource로 읽는다
  - 설정 키 — 목록의 @ConfigurationProperties 10개가 @ConfigurationPropertiesScan(RunningServiceApplication.java:8)으로만 묶인다. 키는 application.properties 72-77, 90-108, 124-140, 149-156
  - 남는 설정 클래스 안의 엔진 값 — S3Properties.gpsTrackBucket(:15, @NotBlank) ↔ storage.s3.gps-track-bucket(:295)·S3_GPS_TRACK_BUCKET, RunningFinishProperties의 엔진 필드 ↔ running-finish.*(112-120)
  - SQL 문자열 — persistence/running/state 어댑터의 JDBC SQL이 running_state_* 테이블을 쓴다. 그 테이블은 load_test/sql/state-db-schema.sql에만 있다(@Profile("state-db"))
  - Spring 이벤트(목록 → 남음) — SettleRunningForAccountDeletionHandler.java:63이 MatchStreamCloseRequestedEvent로 매칭 SSE를 닫는다. saga 1단계가 이것을 직접 내야 한다. 엔진 이벤트 RunningConnectionCloseRequestedEvent·RunningForceFinishRequestedEvent는 발행과 수신이 모두 목록 안이다
  - WS 경로 — websocket.running-endpoint=ws/running(application.properties:74)을 WebSocketConfig(목록)가 등록한다. 공개 경로 규칙(ALB·compose 프록시)과 AppVersionFilter의 업그레이드 처리가 이 경로에 걸린다. SecurityConfig에는 WS 경로 문자열이 없다
  - 메트릭 이름 — runiverse.running.*(state.access·state.loaded·location.goal·finish.*·room.dropped)은 목록 클래스가 내고, room.queue는 남는 RunningChannelConfig.java:18이 낸다. 대시보드·알람과 metrics-convention.md 행을 함께 정리한다

**나가는 조건** — 「지울 기준 A · B」의 A. 12-13은 A 5–7만 봤다(D-140) — 1–4는 운영이 사라져 확인하지 못했다.

### M9 버림 (D-78)

모놀리스 안 호스트가 없어 지울 것이 없다. 번호는 다시 쓰지 않는다.

## 옛 기록

`정함 (D-69)` — 옮기지 않는다.

- **메인에 남는다** — 지금 `running_records` · `running_segments` · `running_splits` · `running_combos`는 메인에 그대로 둔다. 평균 페이스 · 6-1 · 6-2 · 7-1 · 기록 카드는 메인을 읽는다(D-68 · D-92).
- **러닝 DB는 비어서 시작한다** — 새 엔진 방의 기록만 차곡차곡 쌓는다.
- **분리 전 방의 6-1 · 6-2** — 메인이 응답하므로(D-92) 옛 방은 그대로 보인다. 앱이 기록 목록에서 6-1 · 6-2를 방 번호로 다시 여는 것은 12-01에 확인했다(`record_page.dart:121`) — 옛 방을 러닝 DB로 복사하지 않는다.

## 지울 기준 A · B

`제안 (D-37)` — D-21의 '100% 2주 뒤 삭제'를 바꿨다. 성능 기준 숫자는 PREREG 「후보 기준」.

**A — 옛 엔진 (M8)**. 모두 참이어야 한다. — 12-13 M8은 1–4를 확인하지 않고 5–7만 봤다(D-140).

1. 새로 확정되는 방의 100%가 새 엔진인 채로 연속 4주 이상, 슬롯 저녁 20번 이상(주말 정점 포함), 그 사이 슬롯 시간 세션 배포 1번 이상.
2. SQL로 진행 중 옛 엔진 방 0. 마지막 옛 방이 닫힌 뒤 강제 종료 지평(+6시간)과 트랙 TTL(7시간)이 지났고 오래된 혼자 달리기 `RUNNING` 행이 없다.
3. 그 기간 옛 엔진으로 되돌린 적이 없고, 옛 엔진을 꺼 둔(코드는 남은) 채 1–2주가 지났다.
4. 새 엔진이 M0 기준선 이상이다 — 끝내기 성공률 · CDC 지연 · `RUNNING_TRACK_UNAVAILABLE`과 예상 밖 끊김 비율(PREREG 「후보 기준」), ack 없는 기록 0(I1), 대조 누락 0(I5), 보관 · 건너뛴 inbox 0, 끝내기 응답에 자기 결과가 빠진 경우 0, 끝 → 메인 6-1 반영 지연이 기준 안(D-92).
5. 골든 트랙 동등성과 E2E가 SESSION만으로 통과한다(다중 인스턴스 E2E 포함 — 로컬, D-86). 골든 트랙 동등성은 옛 엔진과 함께 메인에서 지웠다 — 세션 저장소에만 남는다.
6. WS 메시지 · 6-1 · 6-2의 api-spec 차이가 없다. 앱에 보이는 것이 바뀌었으면 먼저 iOS · 안드로이드 최소 버전 상향과 옛 버전 ALB 차단(11-03처럼)을 한다.
7. 지우는 PR이 옛 엔진 목록의 파일만 지우고 공유 클래스를 줄인다 — 목록 참조 검사 0.

**B — 버림 (D-78)**. 모놀리스 안 호스트가 없어 지울 기준도 없다. M7의 나가는 조건이 그 몫을 맡는다.

## 새 저장소가 따르는 규칙

| 규칙 | 상태 |
|---|---|
| 메인 규칙을 그대로 따른다 — 레이어 규칙 ([docs/architecture.md](../../architecture.md))(base package만 자기 것), 호환 깨는 변경 묶기(11-03 1.2.0 + ALB 404, legacy/v1_1은 메인에 남는다), 다중 인스턴스 세 경우(E2E도 두 인스턴스) | 운영 중 (메인 규칙) |
| 러닝 DB도 메인처럼 손으로 쓴 SQL — 로컬 · E2E는 JPA + `running-db-extra.sql`, Flyway는 쓰지 않는다 | 정함 (D-100 · D-103, D-56을 바꿈) |
| `WebSocketConfig` → `JwtHandshakeInterceptor` · `RunningWebSocketHandler` 직접 import 예외는 새 저장소에서 다시 정하고, 메인에서는 M8에 뺀다 | 메인은 뺐다 (12-13, M8) |
| 로그 · 메트릭 · API 표면은 logging-convention · metrics-convention · api-convention을 링크하고 베끼지 않는다 | 제안 |
| 세션 안에서만 뜻이 있는 결정은 새 저장소에 `RS-D-01`부터, 서비스 사이 · 플랫폼 결정은 [../decisions.md](../decisions.md)에 `D-` | 정함 (D-60) |
| 이벤트 계약은 더하기만 하고 버전을 붙인다. 공개 픽스처와 양쪽 계약 테스트 | 정함 (D-47) |

## 단계마다 고칠 문서

운영 문서(kafka · cdc · outbox-inbox · msa README의 지금 절)는 만들고 검증한 PR에서만 고친다. 그때까지 여기서 챙긴다. 모든 단계는 [README.md](README.md) 「진행 단계」를 함께 고친다.

| 단계 | 문서 | 고칠 것 |
|---|---|---|
| M0 | [metrics-convention.md](../../metrics-convention.md) 「기본 제공과 직접 만드는 것」, load_test/msa PREREG · RESULTS, platform 「확인할 운영 값」 | 새 서버 지표 예정 행(코드가 들어가면 사용 중), 운영 Grafana에 HikariCP(활성 · 대기) 패널 추가 — 0단계에서 풀 기준선을 못 뽑았다, PREREG 동결 · 결과, 관리 포트와 종료 값 |
| 드레이너를 넣을 때 (EKS, D-85) | [api-spec.md](../../api-spec.md) 5 | `4500`이 계획 종료에도 온다는 메모(계약 그대로, D-42) |
| M1 | 레이어 규칙 ([docs/architecture.md](../../architecture.md)) 「패키지 구조」 「의존 방향」, spec-check 스킬 | 별도 앱 폴더 `running-session-service/` · base package · 옛 엔진 목록 규칙, 검사 규칙 |
| M1 | CLAUDE.md | 빌드 · 테스트 명령, 문서 색인 |
| M2 | api-spec 14장 `서비스 사이 계약 — 메인 ↔ 러닝 세션` (새로) | 이벤트 · 내부 API 본문. architecture 「이벤트 (후보)」 「동기 호출 허용 목록」에는 행과 링크만 남긴다 |
| M2–M3 | [erd.md](../../erd.md) | `outbox_events` CHECK 값, 임시 「러닝 DB」 장, 메인 쪽 사본 표시(D-68 · D-92 — 구간 · 콤보 포함, FK 대상은 그대로), 번호 규칙(러닝 DB 1,000,000부터, 사본은 받은 번호, D-90), `saga_instances`(D-89) |
| M2 | [../kafka.md](../kafka.md) 「이름 — 환경 접두어 `{env}`」 「토픽」, [../cdc.md](../cdc.md), [../outbox-inbox.md](../outbox-inbox.md) 「지금 있는 이벤트」 「받는 쪽 — Inbox」, [../README.md](../README.md) 「이벤트 색인」 「구성 — 지금」 | 만들고 검증한 PR에서 — 이름은 platform 「새 이름」에서 옮긴다 |
| M3 (앱 작업 전) | [api-spec.md](../../api-spec.md) 5-A · 5-B · 5-C · 5-D, 2-3 | 확정 뒤 이탈 요청(러닝 WS `RUNNING_LEAVE`, D-123 — `POST /match-rooms/leave`의 확정된 방 409 `MATCH_LEAVE_UNAVAILABLE`은 M2에 적었다, D-113), 확정 직후 WS 연결 · 대기 멤버 변화 · `RUNNING_READY`를 WS로(매칭 SSE에서 뺌), 최소 버전 — D-73 · D-74. 앱 출시 전에 계약을 먼저 적는다 |
| M5 | verification 「판정과 결과」, load_test/msa RESULTS, rationale 「근거 순위」 | 판정 |
| M6 | [../README.md](../README.md) 「서비스 이름」, [README.md](README.md) 「저장소를 나눌 때」, CLAUDE.md · 루트 README | 실제 이름, runtime.md · erd 러닝 DB 장 옮기기, 문서 색인 |
| M7 (전환 전) | api-spec 7-1 · 2-2 | 7-1은 반영된 뒤 보인다(D-92). `/users/me/status`는 반영 전 `RUNNING`일 수 있다(D-31) |
| M4 (앱 출시 전) | api-spec 5-D · 6-1 · 6-2 · 2-3 앱 스트림 · 12-4 | 끝내기 응답에 내 결과(다시 보내는 ack 포함, D-92 · D-94), 6-1 · 6-2 반영 전 참가자는 달리는 중(D-92), 결과 반영 알림(D-92), 탈퇴는 접수됨(D-89) — 최소 버전 상향과 함께 |
| M7 | architecture 「공개 경로」, msa README 「구성 — 지금」, platform 「지금 (11-25 기준)」 | 세션 규칙(WS)을 운영 중으로, 새 날짜의 지금 구성 |
| M7 (전환 전) | [docs/operations/maintenance-checklist.md](../../operations/maintenance-checklist.md), platform 「Redis」 | '뛰는 방' 쿼리를 러닝 DB로(메인 사본은 `STARTED`를 모른다, D-92), 메인 두 시퀀스 `last_value` < 500,000 확인(D-90) |
| M8 | 레이어 규칙 ([docs/architecture.md](../../architecture.md)), erd 2장 | 옛 엔진 목록 규칙 · WS 직접 import 예외를 지움, 메인에 남는 러닝 테이블만 |
| M8 | 이 문서 | 상태 줄을 기록으로 (M9는 버림, D-78) |

## 정하지 않은 것

1. ~~모놀리스 안 영속성~~ — **정했다 → D-78**: 별도 앱이라 자기 DataSource를 쓰고 메인 영속성 설정과 겹치지 않는다.
2. ~~호스팅 동안 러닝 DB vs 메인 DB 안 스키마~~ — **정했다 → D-78**: 모놀리스 안 호스팅이 없어 처음부터 자기 러닝 DB(dev는 compose의 두 번째 Postgres)를 쓰고, 두 번째 커넥터는 M2에 만든다. test의 러닝 DB 자리는 [../platform.md](../platform.md) 「test 환경」.
3. ~~Flyway를 들이는 때~~ — **정했다 → D-100 · D-103**: Flyway는 쓰지 않는다. 러닝 DB도 손 SQL이다.
4. **힙 `MaxRAMPercentage` 값** — EC2는 50이다(F8 — 서버 전체 메모리 기준이라 75 · 70 · 65는 t3.small 2GB에서 힙 밖 · OS와 합쳐 넘칠 수 있다). EKS에서 파드 메모리 제한을 둔 뒤의 값(75 / 70 / 65)은 SC11(J1–J4) 결과로 정한다.
5. ~~분리 전 방의 결과 다시 보기~~ — **정했다 → D-92**: 앱은 다시 연다(12-01 확인). 6-1 · 6-2를 메인이 응답해 옛 방 복사는 필요 없다.
6. ~~엔진을 적는 자리~~ — **정했다 → D-78**: 방마다 엔진을 적지 않고 메인의 전체 엔진 스위치 하나다(「라우팅」).
7. ~~운영에서 F9를 거는 방법~~ — **정했다 → D-85**: graceful 종료만 넣고, 배포 쪽 정지 대기를 `SHUTDOWN_TIMEOUT`보다 길게 둔다 — test는 `docker stop -t 30`, prod는 시작 템플릿의 `docker run --stop-timeout`(값은 [../platform.md](../platform.md) 「확인할 운영 값」).
8. ~~M6 · M7 순서~~ — **정했다 → D-62**: 저장소를 옮긴 뒤 새 저장소 배포물로 운영 추출한다.
