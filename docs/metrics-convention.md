# Metrics Convention

메트릭 이름·태그·계측 종류·기록 위치 규칙 — 메트릭을 새로 만들거나 고칠 때 모두 이 규칙을 따른다.

## 수집 구조

- 앱은 Micrometer로 기록하고 `/actuator/prometheus`로 노출한다. Prometheus가 주기적으로 긁어 가고(pull), Grafana가 Prometheus를 조회한다.
- 앱은 누적값만 들고 있다(재시작하면 0) — 시각별 기록은 Prometheus에 쌓이고, 증가 속도(`rate()`)는 Grafana에서 계산한다.
- 모든 메트릭에 공통 태그 `application=running-service`를 붙인다.

## 로그와 메트릭의 역할

| | 로그 | 메트릭 |
|---|---|---|
| 답하는 질문 | 누가, 왜 실패했나 | 얼마나 많이, 얼마나 빨리 |
| 식별자 | `userId`·`roomId`로 한 건을 찾는다 | 식별자를 쓰지 않는다 — 합계와 분포만 본다 |

- 알림은 메트릭으로 울리고, 원인은 로그로 찾는다. 알림 → 같은 시간대의 ERROR 로그 → requestId 순서로 추적한다.

## 이름

소문자와 점(`.`)으로 쓰고 `runiverse.`로 시작한다. 두 갈래가 있다.

### 진입점 메트릭

```
runiverse.<프로토콜>.<대상>
```

- 요청·메시지가 들어오는 입구마다 하나씩 두고, 성공·실패를 모두 센다. 기능별 구분은 태그(`domain`·`uri`·`event`)로 한다.
- `<대상>`은 세는 것을 복수 명사로 쓴다 — 같은 프로토콜의 다른 메트릭(`runiverse.websocket.connections`)과 이름이 겹치지 않게 한다.

| 메트릭 | 세는 것 |
|---|---|
| `runiverse.http.requests` | 처리한 HTTP 요청 |
| `runiverse.websocket.messages` | 받은 WebSocket 메시지 |
| `runiverse.sse.events` | 보낸 SSE 이벤트 |
| `runiverse.kafka.messages` | 받은 Kafka 메시지 (예정) |

### 핸들러 메트릭

```
runiverse.<도메인>.<기능 폴더>.<동작>
```

- 진입점 메트릭의 태그 조합으로 구할 수 없는 것만 만든다 — URL 템플릿에 가려진 값, 응답에 드러나지 않는 업무 결과(매칭이 기존 방에 합류했는지 새 방을 열었는지), 핸들러 안 특정 구간의 소요 시간.
- `<도메인>`은 `application/` 아래 패키지, `<기능 폴더>`는 그 아래 `command/`·`query/`의 기능 패키지다.
- `<동작>`은 핸들러 이름의 동사를 소문자로 쓴다(`OpenMatchStreamHandler` → `open`). 동사가 기능 폴더 이름과 같으면 생략한다(`signup/SignUpHandler` → `runiverse.auth.signup`).
- 클래스 이름을 그대로 쓰지 않는다 — 클래스 이름이 바뀌면 새 시계열이 생겨 이전 기록·대시보드·알림이 끊긴다.

### 공통

- Prometheus로 나갈 때 `.`이 `_`로 바뀌고 종류별 접미사가 붙는다(`runiverse_http_requests_total`).
- 단위를 이름에 넣지 않는다 — Timer는 초, 나머지는 `baseUnit`으로 지정한다.
- 결과를 이름으로 가르지 않는다(`...requests.success` ✗) — 태그 `result`로 가른다.

## 태그

**값의 종류가 정해진 것만 태그로 쓴다.** 태그 값 조합마다 시계열이 하나씩 생긴다 — 사용자 수만큼 늘어나는 값을 넣으면 Prometheus 메모리가 버티지 못한다.

| 쓴다 | 쓰지 않는다 |
|---|---|
| `domain=auth\|user\|relationship\|match\|running\|recordcard\|scheduling\|notification\|app\|device\|common` | `userId`, `roomId`, `requestId`, `scheduledJobId` |
| `result=success\|failure` | 이메일, 좌표, 예외 메시지 |
| `reason=<아래 목록>` | 요청 경로 원문 — 템플릿(`/users/{userId}/profile`)만 |
| `decision=<메트릭별 목록>` — 성공·실패가 아닌 업무 판정의 갈래 | |
| `filter=pause\|accuracy\|spike\|gap\|stop` — 트랙 필터 단계 | |
| `store=redis\|db` — 러닝 상태를 둔 저장소 | |
| `target=<메트릭별 목록>` — 접근한 상태의 종류 | |
| `phase=running\|finish` — 러닝 중 배치마다 도는 접근인지, 종료 때 한 번 도는 접근인지 | |
| `operation=read\|write` | |
| `code=<메트릭별 목록>` — WebSocket 닫기 코드, 목록 밖은 `unknown` | |
| `stage=<메트릭별 목록>` — 연결이 어느 단계까지 왔는지 | |
| `step=<메트릭별 목록>` — 한 처리 안의 단계 | |
| `trigger=<메트릭별 목록>` — 처리를 일으킨 쪽 | |
| `lane=<메트릭별 목록>` — 같은 일을 나눠 받는 줄(실행기) | |

- `decision`은 `result`와 섞어 쓰지 않는다. `result`는 처리가 성공했는지, `decision`은 성공한 처리가 어느 쪽으로 판정했는지다. 값 목록은 메트릭마다 아래 직접 만드는 것 표에 적는다.

- **같은 이름의 메트릭은 태그 key 구성이 항상 같아야 한다** — Prometheus 레지스트리가 강제한다. 해당 없는 값도 비우지 않고 정해진 값(`none`·`unknown`)을 넣는다.
- 태그 key는 camelCase, 값은 소문자로 쓴다. `reason`만 코드 이름을 그대로 쓴다.
- 사용자 입력을 태그 값으로 그대로 쓰지 않는다 — 지원하지 않는 event·provider처럼 목록 밖의 값은 `unknown`으로 바꾼다.

### domain

- 요청·메시지를 처리한 코드의 기능 패키지 이름이다. 로그 도메인 태그와 같은 값 집합이다(`[인증]` ↔ `auth`).
- HTTP 요청은 요청에 매핑된 컨트롤러의 패키지다(`/users/me/status` → `user`, `/users/me/running-records` → `running`). 엔드포인트별로 보려면 `uri`·`method`로 거른다.
- 처리할 곳에 닿기 전에 끝난 요청(없는 경로, 보안 필터 거절)은 `common`이다.

### result · reason

| 상황 | result | reason |
|---|---|---|
| 성공 | `success` | `none` |
| 업무 실패 | `failure` | `ErrorCode` 이름(`EMAIL_ALREADY_EXISTS`) |
| 요청 형식·검증 실패 | `failure` | `INVALID_REQUEST`, `MALFORMED_REQUEST_BODY` |
| 없는 경로 | `failure` | `NOT_FOUND` |
| 인증·인가 거절 | `failure` | 해당 코드 이름 |
| 예상 못 한 서버 오류 | `failure` | `INTERNAL_SERVER_ERROR` |
| 실패했는데 원인이 남지 않음 | `failure` | `UNKNOWN` — 원인을 남기지 않는 예외 경로가 생겼다는 신호다. 보이면 코드를 고친다 |

- HTTP는 응답 상태가 4xx·5xx면 `failure`다.
- 응답에서 500으로 숨기는 코드(`USER_NOT_FOUND`)도 `reason`에는 실제 코드를 쓴다 — 운영자는 진짜 원인을 봐야 한다.
- 원인을 코드보다 잘게 나누지 않는다 — 더 자세한 원인은 로그에 있다.

### 프로토콜별 태그

| 메트릭 | 태그 |
|---|---|
| `runiverse.http.requests` | `domain`, `method`, `uri`, `result`, `reason` |
| `runiverse.websocket.messages` | `domain`, `event`, `result`, `reason` |
| `runiverse.sse.events` | `domain`, `event`, `result`, `reason` |
| `runiverse.kafka.messages` | `domain`, `event`, `result`, `reason` |
| `runiverse.websocket.closes` | `domain`, `code` |
| `runiverse.websocket.connections` | `domain`, `stage` |
| `runiverse.sse.connections` | `domain` |

- `uri`는 경로 템플릿이다. 매칭된 템플릿이 없으면(없는 경로, 보안 필터 거절) `UNKNOWN`이다.

## 계측 종류

| 종류 | 쓰는 곳 | 예 |
|---|---|---|
| Counter | 일어난 횟수 | 요청·메시지 수, 외부 API 실패 |
| Timer | 걸린 시간 + 횟수 | 외부 API 호출, 러닝 종료 처리 |
| Gauge | 지금 이 순간의 값 | WebSocket·SSE 연결 수 |
| DistributionSummary | 시간이 아닌 값의 분포 | 러닝 거리 |

- 횟수와 시간을 함께 보려면 Counter를 따로 두지 않고 Timer 하나로 쓴다 — Timer가 횟수도 센다.

## 기록 위치

- **진입점 메트릭:** 레이어를 import하지 않는 공통 장치는 `observability/metrics/`에 둔다. `reason`은 예외를 처리한 presentation(중앙 예외 핸들러, 인증 진입점)이 요청 속성에 남기고, `observability`가 그 값을 읽어 센다 — 속성 key 상수는 `observability`가 소유한다.
- **핸들러 메트릭:** application은 Micrometer를 import하지 않는다. `port/out`의 기록 포트를 호출하고, infrastructure가 `MeterRegistry`로 구현한다.
- **외부 시스템 호출 시간·실패:** infrastructure 어댑터가 직접 기록한다.
- **러닝 상태 저장소 접근:** 어댑터가 `RunningStateMeter`를 거쳐 기록한다. 포트 호출 1번이 1건이다 — 저장소 명령 수로 세면 Redis의 HSET+EXPIRE처럼 DB에선 한 번일 일이 두 번으로 잡혀 저장소끼리 비교할 수 없다. 저장소를 바꿔 끼운 어댑터도 같은 이름·태그로 `store`만 달리 기록한다.

## 기본 제공과 직접 만드는 것

| 기본 제공 | 내용 |
|---|---|
| `http.server.requests` | 엔드포인트별 **응답 시간**·상태 코드 |
| `jvm.*`, `process.*` | 메모리·GC·스레드·CPU |
| `hikaricp.*` | DB 커넥션 풀 — `pool=main`(메인 서버 풀, `spring.datasource.hikari.pool-name`). 풀이 바닥났는지는 `pending`·`timeout`, 오래 쥐는지는 `usage`(누수 감지 10초는 로그로) |
| `lettuce.*` | Redis 명령 |
| `logback.events` | 레벨별 로그 수 — ERROR 증가 알림에 쓴다 |

- 기본 제공으로 나오는 것은 직접 만들지 않는다. 예외: `runiverse.http.requests`는 `http.server.requests`와 요청 수가 겹치지만 `domain`·`reason`을 붙이려고 따로 센다. 응답 시간은 `http.server.requests`로 본다.

직접 만드는 것은 이 표에 먼저 추가하고 나서 만든다.

| 이름 | 종류 | 기록 위치 | 상태 |
|---|---|---|---|
| `runiverse.http.requests` | Counter | `observability/metrics/` | 사용 중 |
| `runiverse.auth.oauthlogin` | Counter | `OauthLoginHandler` → `AuthMetricAdapter` | 사용 중 — `provider=google\|kakao\|apple\|unknown`, `result`, `reason` |
| `runiverse.websocket.messages` | Counter | 러닝 WebSocket 핸들러 | 예정 |
| `runiverse.sse.events` | Counter | 매칭 스트림 연결 | 예정 |
| `runiverse.running.finish.filtered` | DistributionSummary (baseUnit `meters`) | `RunningFinishSteps`(판정) → `RunningMetricAdapter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 사용 중 — `filter=pause\|accuracy\|spike\|gap\|stop`. 종료 확정 1건당(기록이 생기지 않는 종료 포함) 트랙 필터 단계별로 뺀 거리(feature-spec 트랙 필터). 0도 기록한다. 히스토그램을 켠다(1~10,000m). 판정값 조정용 |
| `runiverse.running.finish.gaps` | Counter | `RunningFinishSteps`(판정) → `RunningMetricAdapter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 사용 중 — `decision=accepted\|rejected`. 관측 안 된 칸의 인정·거부 수 |
| `runiverse.running.location.goal` | Counter | `RunningFinishSteps`(자동 종료 판정) → `RunningMetricAdapter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 사용 중 — `decision=finished\|pending`. 러닝 중 누적이 목표를 넘은 배치에서 확정 거리로 끝냈는지, 미달이라 미뤘는지. `pending`이 목표 근처 배치마다 남는 잠금 판정(D-80의 대가) 횟수다 — 사용자 종료(`forced=false`)를 미룬 것은 `runiverse.running.finish.goalpending`이 센다 |
| `runiverse.running.finish.goalpending` | DistributionSummary (baseUnit `meters`) | `RunningFinishSteps`(`forced=false` 종료 판정) → `RunningMetricAdapter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 사용 중 — `forced=false` 종료를 미뤘을 때의 남은 거리(`RUNNING_GOAL_PENDING`의 `remainingMeters`). 화면 거리와 서버 확정 거리가 얼마나 어긋나는지 본다. 히스토그램을 켠다(1~10,000m) |
| `runiverse.running.finish.inprogress` | Counter | `RunningFinisher` → `RunningMetricAdapter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 사용 중 — `trigger=user\|goal`. 끝내기 임대를 잡지 못한 종료 수 — 다른 종료(다시 붙기 전 소켓·강제 종료 워커 등)가 같은 러닝을 끝내는 중이다(D-82). `goal`은 목표 도달 자동 종료, `user`는 `RunningFinisher.finish`를 거친 나머지 전부다(`RUNNING_FINISH`·강제 종료 워커·탈퇴 정리를 가르지 않는다). `RUNNING_FINISH`는 `RUNNING_TRACK_UNAVAILABLE`로 답하므로 저장소 장애와 이 값으로 가른다 |
| `runiverse.running.result.oversized` | Counter | `ParticipantResultOutboxAdapter`(러닝 세션 서버) | 사용 중 — 참가자 결과(api-spec 14-3) 본문이 크기 상한(`running-result.max-payload-size`)을 넘어 아웃박스에 쓰지 않고 확정을 실패시킨 수(D-120). 분석 상한 때문에 0이어야 한다 — 0이 아니면 그 참가자는 끝낼 수 없다 |
| `runiverse.running.room.dropped` | Counter | `RunningRoomMessageDropHandler`(러닝 방 채널 두 실행기의 거절 처리) (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 사용 중 — `lane=replaceable\|control`, `event=progress\|combo\|finished\|supersede\|ready\|members\|account-close\|unknown`(`ready` · `members`는 확정 뒤 대기의 READY · 멤버 변화, `account-close`는 탈퇴한 사람의 연결 닫기 — 셋 다 `control`). 러닝 방 채널(`running:room:*`) 대기 줄이 꽉 차 버린 메시지 수(D-87). `replaceable`은 다음 배치가 덮어쓰는 진행 · 콤보, `control`은 다시 오지 않는 `FINISHED` · `SUPERSEDE`와 위 셋이다 — `control`이 0이 아니면 상대 화면이 틀린 채 남았다. 로그는 처음 한 번, 그 뒤 10초에 한 줄로 모으므로 정확한 총량은 이 값으로 본다. 서버가 꺼지는 중 실행기가 거절한 메시지도 센다(로그는 남기지 않는다) — 종료 직전에 늘어난 값은 넘침이 아니다(F7) |
| `runiverse.running.room.queue` | Gauge | `RunningChannelConfig`(두 실행기) (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 사용 중 — `lane=replaceable\|control`. 지금 대기 줄에 선 메시지 수. 버림 카운터는 이미 넘친 뒤라 넘치기 전 신호로 본다. 용량은 `running-room-listener.queue-capacity` · `control-queue-capacity` |
| `runiverse.running.state.access` | Timer | 러닝 상태 어댑터 → `RunningStateMeter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 사용 중 — `store=redis\|db`, `target=track\|distance\|status\|combo_snapshot\|combo_pair\|combo_segment`, `phase=running\|finish`, `operation=read\|write`, `result`. 러닝 상태 저장소 왕복의 횟수·시간. 같은 부하를 `store`만 바꿔 돌려 Redis와 DB를 비교한다. 히스토그램을 켠다(100µs~5s — Redis가 1ms 아래라 기본 하한이면 분포가 첫 칸에 몰린다) |
| `runiverse.running.state.loaded` | DistributionSummary (baseUnit `items`) | 러닝 상태 어댑터(종료 집계 읽기) → `RunningStateMeter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 사용 중 — `store=redis\|db`, `target=track\|combo_segment`. 종료 때 러닝 하나치를 통째로 읽은 개수(좌표 수, 콤보 구간 수). 저장소 물리 단위(stream 엔트리·행)가 아니라 논리 단위로 센다. `state.access`의 시간과 나눠 1,000개당 시간으로 저장소를 비교한다. 히스토그램을 켠다(1~30,000) |
| `runiverse.websocket.connections` | Gauge | `RunningWebSocketHandler`(연결 수립·종료)·`RunningSessionRegistryAdapter`(명부 크기) | 예정 — `domain=running`, `stage=open\|started`. 인스턴스마다 지금 열린 러닝 소켓 수(`open`)와 `RUNNING_START`를 마친 세션 수(`started`). 배포 때 끊기는 인원, 계획 종료가 끝났는지, 자동 확장 신호로 본다. 이름은 정하지 않음 — `…sessions.active` 꼴과 함께 [msa/running-session-service/verification.md](msa/running-session-service/verification.md) 「정하지 않은 것」 1에서 정한다 |
| `runiverse.sse.connections` | Gauge | `AppStreamRegistryAdapter`·`MatchStreamRegistryAdapter` | 예정 — `domain=app\|match`. 인스턴스마다 지금 열린 SSE 연결 수 |
| `runiverse.websocket.closes` | Counter | `RunningWebSocketHandler.afterConnectionClosed` | 예정 — `domain=running`, `code=1000\|1001\|1006\|1009\|1011\|4001\|4500\|unknown`(목록 밖 코드는 `unknown`). 닫힌 러닝 연결 수 — 배포·장애 때 끊김을 close code별로 본다 |
| `runiverse.running.start` | Counter | `StartRunningHandler` → `RunningMetricAdapter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 예정 — `decision=first\|reconnect`. 처리한 `RUNNING_START` 중 참가자가 `JOINED`였으면 `first`, 이미 `RUNNING`이면 `reconnect`(재연결·앱 재시작). 배포·장애 뒤 재연결 몰림을 본다 |
| `runiverse.running.location.gaps` | Counter | `UpdateRunningLocationHandler` → `RunningMetricAdapter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 예정 — 배치의 첫 새 좌표 `sequence`가 서버가 받은 마지막 `sequence` + 1보다 클 때 1. 러닝 중 서버 트랙에 빈 순번이 생긴 횟수(재시작·장애로 잃은 좌표, 재전송 누락). 종료 때 칸 단위로 세는 `runiverse.running.finish.gaps`와 다르다 |
| `runiverse.running.finish.step` | Timer | `RunningFinishSteps`(판정·확정)·`RunningFinisher`(봉인) → `RunningMetricAdapter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 예정 — `step=lock_player\|lock_room\|load_weight\|load_track\|filter\|analyze\|upload_track\|load_weather\|insert_record\|update_avg_pace`, `trigger=user\|goal\|force\|account_deletion`, `result`. 끝내기 한 건 안의 단계별 시간 — 잠금·커넥션을 쥔 판정·확정과 임대만 쥔 봉인(`analyze`·`upload_track`·`load_weather`)이 끝내기 시간을 얼마나 차지하는지 본다(D-82, [PREREG](../load_test/msa/PREREG.md) 「후보 기준」 `K-SC9-5`). 탈퇴 정리는 탈퇴 트랜잭션 안에서 불러 봉인도 잠금을 쥔 채 돈다([msa/running-session-service/migration.md](msa/running-session-service/migration.md) 「지금 얽힌 곳」). `lock_player`·`lock_room`은 판정과 확정에서 한 번씩 잰다. `force`·`account_deletion`을 가르려면 호출하는 쪽이 출처를 넘겨야 한다 — 지금 `RunningFinisher`는 `forced`와 목표 도달만 안다. 히스토그램을 켠다 |
| `runiverse.running.combo.breaks` | Counter | `UpdateRunningComboJudge` → `RunningMetricAdapter` (러닝 세션 서버 — 메인 발행부는 M8에 지웠다, D-140) | 예정 — `decision=finished\|paused\|standing\|apart`. 판정이 끊은 콤보 수와 갈래(`RunningComboEvaluator` 판정 순서). 연결이 끊긴 동안은 콤보를 붙잡아 두므로, 재연결 뒤 `apart`가 느는지로 끊김이 콤보를 깼는지 본다 |
| `runiverse.running.replica.lag` | Timer | `ApplyParticipantResultHandler` · `ApplyRoomCombosHandler` → `ReplicaLagRecorder`(트랜잭션 끝난 뒤) → `ReplicaMetricAdapter` | 사용 중 — `event=participant_result\|room_combos`(api-spec 14-3 · 14-4), `result`(커밋이면 `success`, 롤백이면 `failure` — 다시 받거나 보관된다). Kafka 레코드 시각(러닝 DB 커넥터가 이벤트를 처리한 시각)부터 메인 사본 반영 트랜잭션이 끝날 때까지 — 종료 뒤 최종 일관 창에서 WAL을 읽은 뒤의 길이다. 그 앞(WAL을 읽기까지)은 슬롯 지연 · heartbeat 알람(D-101)이 본다. inbox가 거른 중복과 계약 위반(매퍼 · 콤보 경로 검사)은 재지 않는다 — 보관 알람이 본다. 레코드 시각이 없으면 재지 않는다. 시계가 어긋나 음수면 0으로 센다. 히스토그램을 켠다(10ms~1h). 복제 슬롯 지연은 인프라 지표다([msa/platform.md](msa/platform.md) 「관측」). 결과 리스너가 꺼져 있으면(D-110) 나오지 않는다. 기능 폴더가 `result` · `roomcombo` 둘이라 이름은 `replica`로 묶는다 |
| `runiverse.running.reconcile.count` | Gauge | 메인 · 세션 `CountReconcileWindowHandler`(1분 주기 작업) → `ReconcileMetricAdapter` | 사용 중 — `kind=records\|segments\|splits\|combos`. 끝난 시각(기록 `end_at`, 콤보 `end_at`)이 `[지금 − reconcile.window(6h), 지금 − reconcile.grace(5m))`에 드는 수(D-131). 메인은 세션에서 온 것만 센다(기록 · 조각 번호 1,000,000 이상, 구간은 그 기록에 딸린 것, 콤보는 그런 기록이 있는 방). 두 앱이 같은 이름으로 내고 `application`으로 갈린다 — 알람은 세션 − 메인 차이를 본다. 주기 작업이 센 값이라 긁을 때 DB를 읽지 않는다. 인스턴스마다 같은 표를 세므로 `max`로 본다. 처음 예정했던 `runiverse.running.replica.missing`(누락 수)을 바꿨다 — 두 DB를 함께 읽는 앱이 없다 |
| `runiverse.kafka.messages` | Counter | 성공: `KafkaMessageMetricsInterceptor`(리스너 컨테이너의 `RecordInterceptor`) · 실패: `KafkaConsumerConfig` 오류 처리기 → `KafkaMessageMeter` (메인 · 세션 같은 모양) | 사용 중 — `domain`(처리한 리스너의 기능 패키지 — 메인 결과 · 세션 방 확정 · 세션 사용자 변경은 `running`, 메인 탈퇴 정리 완료는 `user`, 음악 완료는 `recordcard`, 목록 밖 토픽은 `common`), `event`(토픽 이름에서 `{env}.`를 뺀 것, 목록 밖은 `unknown`), `result`, `reason=none\|ARCHIVED\|SKIPPED`(보관 표에 남기고 넘김 · 로그만 남기고 넘김). 받은 메시지를 마지막 결과로 한 번씩 센다 — 잠깐 생긴 문제로 다시 받는 동안과 보관이 실패해 다시 받는 것은 세지 않는다. inbox가 거른 중복은 정상 처리라 `success`다. 건너뜀 · 보관 알람을 여기에 건다(D-51, 「알람」) |
| `runiverse.user.deletion.stalled` | Gauge | `ResendAccountCleanupHandler`(다시 보내기 주기 작업) → `AccountDeletionMetricAdapter` | 사용 중 — 태그 없음. 접수 뒤 `account-deletion.cleanup-retry.stalled-after`(1시간)가 지나도 끝나지 않은 탈퇴 수(D-127). 주기 작업이 돌 때 센 값이라 긁을 때 DB를 읽지 않는다. 인스턴스마다 같은 표를 세므로 합치지 말고 `max`로 본다. 0이어야 한다 |
| `runiverse.scheduling.jobs.stuck` | Gauge | `RedriveOverdueJobsHandler`(밀린 예약 다시 돌리기 주기 작업) → `SchedulingMetricAdapter` | 사용 중 — 태그 없음. 다시 돌려도 `scheduling.redrive.max-failures`(5)번 실패해 더 집지 않는 예약 행 수(D-128). 주기 작업이 돌 때 센 값이다. 인스턴스마다 같은 표를 세므로 `max`로 본다. 0이어야 한다 |
| `runiverse.match.close.overdue` | Gauge | `RedriveOverdueJobsHandler` → `SchedulingMetricAdapter` | 사용 중 — 태그 없음. `MATCHING`인데 마감 시각 + `scheduling.redrive.grace`(30초)가 지난 방 수(매칭 · 초대 방, 숨긴 방 포함, D-71 · D-128). 주기 작업이 돌 때 센 값이다. `max`로 본다. 0이어야 한다 |
| `runiverse.cdc.heartbeat.age` | Gauge | 메인 · 세션 `RecordCdcHeartbeatAgeHandler`(30초 주기 작업) → `CdcMetricAdapter` | 사용 중 — 태그 없음, 단위 초. 자기 DB의 커넥터가 `cdc_heartbeats`에 마지막으로 쓴 뒤 지난 시간 — 메인은 메인 커넥터(D-101 · D-129), 세션은 러닝 DB 커넥터(D-134)다. 두 앱이 같은 이름으로 내고 `application`으로 갈린다. 커넥터는 1분마다 쓴다. 주기 작업이 잰 값이라 긁을 때 DB를 읽지 않는다. 재기 전에는 NaN, 한 줄도 없으면 +Inf. 인스턴스마다 같은 표를 보므로 `max`로 본다. `cdc.heartbeat-monitor.enabled`(기본 꺼짐)를 켠 환경에서만 잰다 — 메인 로컬에는 표가 없고, 세션 로컬은 표만 있고 커넥터가 없어 +Inf가 된다 |
| `runiverse.running.room.confirmed.lag` | Timer | 세션 `ConfirmRunningRoomHandler` → `RoomConfirmedLagRecorder`(트랜잭션 끝난 뒤) → `RoomConfirmedMetricAdapter` | 사용 중 — `result`(커밋 `success`, 롤백 `failure`). Kafka 레코드 시각(메인 커넥터가 방 확정을 처리한 때)부터 세션이 러닝 DB에 넣는 트랜잭션이 끝날 때까지(D-101 · D-129). inbox가 거른 중복과 레코드 시각이 없는 메시지는 재지 않는다. 음수는 0. 히스토그램을 켠다(10ms~1h). 컨슈머가 아예 멈추면 표본이 없으므로 건수 지연(`kafka_consumer_fetch_manager_records_lag`, Spring Boot가 붙이는 Kafka 클라이언트 지표)과 함께 본다 |

- 위 예정 행 중 `websocket.connections`부터 `kafka.messages`까지는 러닝 세션 분리 검증이 쓴다 — 어디에 쓰는지는 [msa/running-session-service/verification.md](msa/running-session-service/verification.md) 「지표」. 세션 서버가 기록하게 돼도 이름·태그는 바꾸지 않는다 — 서버는 공통 태그 `application`으로 가른다.

## 알람

메트릭에 거는 알람과 울렸을 때 볼 것이다. 규칙은 모니터링 쪽 Grafana에 건다 — 이 표가 정본이고 저장소 밖 설정은 이 표를 따른다.

| 조건 | 등급 | 뜻 | 울리면 |
|---|---|---|---|
| `runiverse.running.room.dropped{lane="control"}` 5분 증가 ≥ 1 | 즉시 | `FINISHED` · `SUPERSEDE`를 잃었다 — 상대 화면에 '뛰는 중'이 남거나 옛 소켓이 남는다(스스로 바로잡히지 않는다) | 아래 「버림 원인 가르기」 |
| `runiverse.running.room.queue{lane="control"}` ≥ `control-queue-capacity`의 50%, 1분 지속 | 경고 | 작은 줄이 넘치기 직전 | 같다 |
| `runiverse.running.room.dropped{lane="replaceable"}` 5분 증가 > 0 | 경고 | 몰림 — 진행 · 콤보가 잠깐 늦다(다음 배치가 덮어쓴다). 반복되면 증설 검토 | 같다 |
| `runiverse.running.room.queue{lane="replaceable"}` ≥ `queue-capacity`의 80%, 1분 지속 | 경고 | 큰 줄이 넘치기 직전 | 같다 |
| `max(runiverse.cdc.heartbeat.age{application="running-service"})` ≥ 180초, 2분 지속 (D-101 · D-129) | 즉시 | 메인 → 세션 CDC가 멈췄다 — 방 확정 · 사용자 변경 · 탈퇴 정리 요청이 세션에 가지 않는다. 앱은 '방 준비 중'으로 기다린다 | Connect · 슬롯 · 커넥터 상태([msa/cdc.md](msa/cdc.md)). 6시간을 넘으면 그 방들을 사람이 벌 없이 정리한다 |
| `max(runiverse.cdc.heartbeat.age{application="running-session-service"})` ≥ 180초, 2분 지속 (D-92 · D-134) | 즉시 | 러닝 DB → 메인 CDC가 멈췄다 — 참가자 결과 · 방 콤보 · 탈퇴 정리 완료가 메인에 가지 않는다. 결과 화면(6-1 · 6-2)에 막 끝낸 러닝이 없고, 탈퇴가 '처리 중'에 머문다. 끝낸 본인도 자기 결과를 못 본다(D-138 4) | 러닝 DB 커넥터 · 슬롯 상태([msa/platform.md](msa/platform.md) 「러닝 DB CDC」). 커넥터가 돌아오면 밀린 WAL부터 다시 읽는다 — 슬롯이 WAL을 버렸으면(`max_slot_wal_keep_size` 초과) 그 구간의 결과를 다시 내기 도구(D-92)로 보낸다. 멈춘 동안 대조 알람(I5)도 함께 울릴 수 있다 |
| 세션 `runiverse.running.room.confirmed.lag`의 5분 최대 ≥ 60초, 또는 세션 `max(kafka_consumer_fetch_manager_records_lag{topic="{env}.running-room.confirmed"})` > 0이 2분 지속 (D-101 · D-129) | 즉시 | 세션이 방 확정을 늦게 읽거나(타이머) 아예 읽지 못한다(건수 지연이 줄지 않음). 앱은 '방 준비 중'으로 기다린다 | 세션 `[러닝] 방 확정` 로그 · 컨슈머 그룹 지연 · 같은 때 heartbeat 알람이 함께 울렸으면 메인 커넥터 쪽이다. 세션 inbox 보관은 아래 ARCHIVED 알람이 본다 |
| `runiverse.kafka.messages{result="failure", reason="ARCHIVED"}` 5분 증가 ≥ 1 (D-101 · D-105 · D-110 · D-114 · D-126) | 즉시 | 처리하지 못한 메시지를 보관했다 — `application`으로 어느 쪽인지 본다. 세션이면 그 방(방 확정)이 세션에 없고, 메인이면 그 참가자 결과 · 방 콤보가 메인 사본에 없거나(`running`) 그 사용자가 탈퇴 처리 중에 머문다(`user`, D-126) | 그 앱 DB의 `inbox_archived_events` 행(`error` · `payload`)으로 원인을 고치고 다시 넣는다. 같은 때 `[공통] Kafka 메시지 보관 후 건너뜀` ERROR 로그가 남는다. 알람은 보관한 그때 한 번 울린다 — 남은 행은 `SELECT count(*) FROM inbox_archived_events`로 본다 |
| `runiverse.kafka.messages{result="failure", reason="SKIPPED"}` 5분 증가 ≥ 1 (D-51 · D-114) | 경고 | 음악 완료 · 사용자 변경을 처리하지 못해 로그만 남기고 넘겼다 — 음악은 '생성 중'으로 남고, 사용자 변경은 다음 방 확정이 새 값을 싣는다(D-97) | `[공통] Kafka 메시지 처리 건너뜀` ERROR 로그의 위치(토픽 · 파티션 · 오프셋)로 메시지를 찾아 원인을 본다 |
| `max(runiverse.user.deletion.stalled)` > 0, 5분 지속 (D-89 · D-127) | 즉시 | 탈퇴 접수 뒤 1시간이 지나도 계정이 지워지지 않았다 — 다시 보내도 세션 · Kafka · Connect가 답하지 않거나, 넘긴 자리가 계속 남아 미루고 있다. 사용자는 그동안 로그인 · 재가입이 403이다 | `SELECT saga_id, target_id, attempts, last_error, created_at FROM saga_instances WHERE state = 'PENDING' ORDER BY created_at`로 건을 찾는다. `last_error`가 '넘긴 자리가 남아 있다'면 그 사용자의 활성 참가(`running_room_sessions`)를, 비어 있으면 메인 커넥터 · 세션 컨슈머 · `inbox_archived_events`를 본다. 자동으로 되돌리지 않는다 |
| kind마다 `max(runiverse.running.reconcile.count{application="running-session-service"})` − `max(runiverse.running.reconcile.count{application="running-service"})` > 0, 10분 지속 (I5, D-131) | 즉시 | 러닝 DB에 있는 기록 · 조각 · 구간 · 콤보가 메인 사본에 없다 — 결과 화면(6-1 · 6-2)에 그 러닝이 없거나 모자라다. 반영 중 몇 초 · 창 경계 한 주기의 차이는 10분 지속이 거른다 | 러닝 DB와 메인에서 같은 창의 `running_record_id`를 뽑아 빠진 번호를 찾고, 메인 `inbox_archived_events` · 결과 리스너 · 러닝 DB 커넥터를 본다. 고치는 것은 다시 내기 도구(D-92) |
| `max(runiverse.scheduling.jobs.stuck)` > 0, 5분 지속 (D-128) | 즉시 | 메인 예약 행이 다시 돌려도 5번 실패해 멈췄다 — 그 마감 · 리마인더가 돌지 않는다. 마감이 멈춘 방은 서버가 닫지 않으니 사람이 닫는다(D-140) | `[예약] 밀린 예약 멈춤` ERROR 로그와 `SELECT scheduled_job_id, job_type, target_id, execute_at FROM scheduled_jobs WHERE is_sent = false AND failed_attempts >= 5`로 건을 찾아 원인을 고친 뒤 `failed_attempts`를 0으로 되돌린다(다음 주기가 다시 돌린다) |
| `max(runiverse.match.close.overdue)` > 0, 5분 지속 (D-71 · D-128) | 즉시 | 마감 시각이 지났는데 `MATCHING`인 방이 남았다 — 시작 시각이 오면 그 방은 시작하지 못한다 | 그 방의 `MATCH_CLOSE` 행(`is_sent` · `failed_attempts`)과 `[예약]` 로그를 본다. 행이 없으면 방 만들기 때 예약이 빠진 것이다. 서버가 닫지 않으니(D-140) 마감을 다시 돌리거나 사람이 닫는다 |

**버림 원인 가르기** — 러닝 방 채널은 세션에만 있다(위 네 알람은 `application="running-session-service"`). 같은 시각의 `[러닝] 방 채널 메시지 전달 건너뜀` 로그(큰 줄 WARN, 작은 줄 ERROR)를 본다.
1. `completedSinceLog`가 크고 `activeThreads`가 스레드 수와 같다 → **양이 많다**. 스레드 · 대기 줄을 환경 변수(`RUNNING_ROOM_LISTENER_*`)로 늘리거나 인스턴스를 늘린다.
2. `completedSinceLog`가 작고 `busyAt`이 WebSocket 전송(`sendMessage` 등)이다 → **전송이 막혔다**. 느린 클라이언트 · 네트워크를 본다 — 늘려도 다시 찬다.
3. `busyAt`이 그 밖(Redis · DB 등)이다 → 그 저장소 지연을 본다.
4. 작은 줄 ERROR의 `lastRoomId` · `lastEvent`로 영향받은 방을 찾는다.

## 노출

- `management.endpoints.web.exposure.include=health,prometheus` — 나머지 actuator 엔드포인트는 열지 않는다.
- `/actuator/prometheus`는 인증 없이 긁히지만 외부에서 닿으면 안 된다 — 네트워크에서 막는다(로드밸런서에 노출하지 않거나 별도 관리 포트).
- 응답 시간 백분위(p95·p99)는 Grafana에서 계산하도록 히스토그램을 켠다. 앱에서 백분위를 직접 계산하지 않는다 — 인스턴스 여럿의 값을 합칠 수 없다.
