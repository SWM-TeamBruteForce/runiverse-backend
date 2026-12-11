# Architecture

클린 아키텍처 + DDD. 패키지 루트는 `com.runiverse.running_service`다.

## 의존 방향

```
presentation ──▶ [port/in] application [port/out] ◀── infrastructure
                                │
                                ▼
                              domain
```

- `domain`은 어떤 레이어도 import하지 않는다 — Spring·JPA에도 의존하지 않는다.
- `application`이 포트를 소유하고, `presentation`은 `port/in`을 호출하며 `infrastructure`는 `port/out`을 구현한다.
- 그림은 코드 의존 방향이다.
- `observability`는 레이어 바깥의 교차 관심사(로그 추적 등)다. 어떤 레이어도 import하지 않는 말단이며, `presentation`·`infrastructure`만 참조한다 — `domain`·`application`은 참조하지 않는다. 유스케이스의 로그는 SLF4J 호출만으로 MDC 값이 붙으므로 import가 필요 없다.
- 메트릭은 application이 Micrometer를 import하지 않는다 — 업무 결과는 `port/out`의 기록 포트로 남기고 infrastructure가 구현한다([metrics-convention.md](metrics-convention.md)).
- `legacy`는 구버전 앱 호환 계층이다. 다른 패키지를 참조해도 되지만 **`legacy` 밖에서 `legacy`를 참조하지 않는다** — 운영에서 막은 뒤에도 언제든 폴더째 지울 수 있어야 하므로, 하나라도 참조하면 삭제가 컴파일 오류가 된다(1.1.x는 ALB에서 막고 폴더를 보존 중이다 — api-spec.md 「1.1.x 호환 경로」). spec-check 스크립트가 확정 위반으로 잡는다. 동작은 새 유스케이스를 그대로 부르고, 옛 경로·이벤트 이름·와이어 형식만 맞춘다. 같은 경로라 폴더에 둘 수 없는 잔재(옛 필드)는 `// LEGACY(v<버전>)` 주석으로 표시한다.

## 패키지 구조

```
domain/
  <domain>/             aggregate · vo · exception
  common/exception/     BusinessException · ErrorCode (도메인용)
  common/vo/            UserId · Platform · VersionName (여러 도메인 공용)

application/
  <domain>/command/     상태를 바꾸는 유스케이스 — 기능별 Command · Handler · Result(선택)
  <domain>/query/       조회 유스케이스 — 기능별 Query · Handler · Result
  <domain>/port/in/     *Usecase — Handler가 구현
  <domain>/port/out/    아웃바운드 인터페이스 · 전용 입출력 모델
  <domain>/exception/   외부 확인이 필요한 실패
  <domain>/common/      한 도메인 안의 여러 유스케이스가 함께 쓰는 정책·조립기 (포트는 두지 않는다)
  common/exception/     BusinessException · ErrorCode (유스케이스용)
  common/port/out/      도메인에 매이지 않는 공통 아웃바운드 포트
  common/               여러 도메인의 유스케이스가 함께 쓰는 정책 (포트는 두지 않는다 — 예: ImageContentType)

infrastructure/         기술 단위 — persistence · redis · kafka · security · oauth · mail · storage · identifier · config 등
  kafka/                서비스 사이 메시지 — Kafka 이름(환경 접두어)·outbox/·inbox/. 아웃박스·inbox 테이블은 JPA여도
                        persistence/가 아니라 여기 둔다 — 도메인 데이터가 아니라 메시지 전달 장부다.
                        앱이 Kafka에 직접 보내지 않아도(아웃박스는 Debezium이 발행) 여기다.
                        규칙·Kafka 구성·CDC는 docs/msa/

presentation/
  <domain>/             controller · request · response
  <domain>/sse/         SSE 연결 · 설정
  <domain>/websocket/   WebSocket 핸들러 · 연결 · 메시지
  <domain>/kafka/       Kafka 리스너 · 메시지 — 다른 서비스의 이벤트를 받아 port/in을 부른다
  common/exception/     GlobalExceptionHandler · *ErrorCode · ErrorExposurePolicy
  common/filter/        서블릿 필터와 그 등록 설정
  common/response/      ErrorResponse
  common/security/      JwtAuthenticationEntryPoint · JwtAccessDeniedHandler
  common/websocket/     WebSocketEnvelope

observability/
  logging/              RequestIdFilter · MDC 키 상수 · 로그 태그
  metrics/              진입점 메트릭 수집 · 요청 속성 키 상수

legacy/
  v<major>_<minor>/<domain>/   그 버전 앱용 옛 경로 — controller · request · response · sse, 클래스는 Legacy* 접두사
```

- **러닝 세션 서버는 별도 앱이다** — 별도 저장소 [runiverse-running-session-backend](https://github.com/SWM-TeamBruteForce/runiverse-running-session-backend)(패키지 `com.runiverse.running_session`)에 같은 레이어 모양으로 있다. 메인과 서로 import할 수 없다 — 같이 쓰던 코드는 복사하고 동등성 테스트로 맞춘다(docs/msa/running-session-service/migration.md 「앱 모양」).
- **옛 러닝 엔진은 M8에 지운다** — `running-service/legacy-engine.txt`의 클래스를 새 파일에서 쓰지 않는다. CI의 경계 검사(`check_legacy_engine.py`)가 막는다(migration.md 「경계 검사」).

## 요청 흐름

```
AuthController ──▶ SignUpUsecase ──▶ SignUpHandler ──▶ SaveUserPort ──▶ UserPersistenceAdapter
                     (port/in)       @Transactional      (port/out)        (infrastructure)
                                           │
                                      new User(…)  ← domain
```

경계마다 데이터 표현이 `SignUpRequest` → `SignUpCommand` → `User` → `UserJpaEntity`로 바뀐다. 변환은 경계를 넘기는 쪽이 한다: 컨트롤러는 `Command`를 만들고, 어댑터는 `toDomain()`으로 되돌린다.

## 레이어별 규칙

- **domain/**: VO는 생성 시점에 검증하고 도메인 예외를 던진다.
- **application/**: 상태 변경은 `command/`, 조회는 `query/`에 두고 후자에 `@Transactional(readOnly = true)`를 건다. 단, 필터가 모든 요청마다 부르는 버전 판정(`CheckAppVersionHandler`)은 쿼리 하나뿐이라 트랜잭션을 열지 않는다. `port/in`은 둘을 구분하지 않는다. 그 아래 기능 패키지는 **같은 비즈니스 개념·정책 때문에 함께 바뀌는 유스케이스**로 묶는다 — 화면·엔드포인트·필드 수는 기준이 아니다. 같은 기능이 양쪽에 있으면 이름이 겹치는 것이 정상이다. DB 트랜잭션은 application에서 관리한다. 보통 Handler가 경계지만 필요하면 내부 컴포넌트가 맡고, Redis 전용처럼 DB를 쓰지 않으면 경계가 없어도 된다. 참가자와 방을 함께 잠그면 참가자 → 방 순서로 잠근다(엇갈리면 교착). flush 때의 UPDATE도 잠금으로 센다.
- **port/out**: 작고 응집된 인터페이스로 나누고 Handler에는 필요한 포트만 주입한다. 사용 유스케이스나 변경 이유가 다르면 포트를 분리한다.
- **infrastructure/**: 도메인 ↔ JPA 변환을 맡는다. application 포트의 기본 기술 구현체는 `*Adapter`로 명명한다. 외부 제공자와 직접 통신하면 `*Client`, 여러 Client를 선택해 application 포트를 구현하면 `*Router`로 명명한다. 인스턴스 로컬 상태를 보관하며 그 조회 포트를 겸하는 컴포넌트는 `*Registry`로 명명할 수 있다. 같은 애그리거트·저장 기술의 포트는 어댑터 하나가 함께 구현할 수 있다.
- **presentation/**: 컨트롤러와 그 request·response는 API가 다루는 리소스의 도메인에 둔다. 경로가 아니라 리소스로 정한다 — `/users/me/running-records`는 러닝 기록이라 `running`, `/users/me/status`는 매칭·러닝 상태를 묶은 사용자 상태라 `user`다. HTTP 메트릭·중앙 예외 로그의 도메인이 이 패키지로 정해진다. 컨트롤러 처리 중 발생한 예외는 `GlobalExceptionHandler`, 인증 진입 실패는 `AuthenticationEntryPoint`에서 변환한다.

## 다중 인스턴스 (로드 밸런서 뒤)

운영은 ALB 뒤에 인스턴스가 여러 대다. 같은 사용자의 요청·재연결도 매번 다른 인스턴스로 갈 수 있다. **구현·리뷰·테스트 때 "인스턴스가 한 대"라고 가정하지 않는다.**

- **공유 상태는 DB·Redis뿐이다.** 인스턴스 메모리(`*Registry` — SSE·WebSocket 연결, 방 명부, 채널 구독)는 그 인스턴스에 붙은 연결만 안다. 메모리 명부는 DB(예: `running_room_sessions`)의 사본이라 정본과 어긋날 수 있다.
- **인스턴스 사이 전달은 커밋 후 Redis pub/sub으로 한다.** 받은 인스턴스는 **자기 메모리만** 만진다 — 다른 인스턴스의 메모리를 조회하거나 고치지 않는다.
- **메모리 상태를 만들거나 바꾸면 아래 세 경우를 모두 따진다.** 각 경우에 연결표·명부·구독이 어떻게 남는지 적어 보고, 한 사람이 두 곳에 남거나 정리가 영영 안 되는 경우가 없어야 한다.
  1. **같은 인스턴스에서 새 연결로 갈아탈 때** — 옛 연결의 종료 처리는 "내 연결일 때만 정리"(새 연결 보호) 가드에 걸려 건너뛰어진다. 그래서 옛 기록(예: 옛 방 명부)은 **새 연결 쪽(`join`)이 먼저 정리**해야 한다.
  2. **다른 인스턴스로 다시 붙을 때** — 새 인스턴스는 옛 연결을 모른다. 옛 연결은 대체(supersede) 알림으로 **그 연결을 든 인스턴스가 스스로** 닫게 한다. 알림에는 이긴 연결 ID를 실어, 보낸 인스턴스가 자기 알림을 되받아 새 연결을 닫지 않게 한다(순서 보장은 아니다 — 거의 동시에 두 번 다시 붙으면 앞선 알림이 최신 연결을 닫을 수 있다. 매칭 SSE는 앱이 다시 붙어 바로잡지만, 러닝 WS는 앱이 `4001`에 다시 붙지 않는다 — 세션은 알림에 이긴 연결의 등록 시각을 싣고 그보다 먼저 등록된 연결만 닫는다, D-118). 채널은 옛 연결을 든 인스턴스가 **반드시 듣는** 채널이어야 한다 — 사용자가 방을 옮길 수 있으면 방 채널로는 부족하다(옛 인스턴스는 새 방을 구독하지 않는다).
  3. **종료 처리가 늦게 돌 때** — 연결 종료 콜백은 순서가 보장되지 않는다. 늦게 돈 정리가 그 사이 생긴 새 상태를 지우지 않아야 한다. 가드는 **그 인스턴스의** 연결표만 본다 — 다른 인스턴스의 대체로 닫힌 연결은 가드를 통과하므로, 종료 처리에 부수 효과(알림 등)가 있으면 대체하는 쪽이 표에서 먼저 빼고 닫는다(매칭 `CloseSupersededMatchStreamHandler`). 러닝은 이 경우 `DISCONNECTED`가 늦게 퍼지는 것을 알고 둔다(api-spec 5-D 전이 규칙).
- **pub/sub은 한 번 보내고 끝이다.** 그 순간 Redis와 끊긴 인스턴스는 알림을 놓친다. 러닝 방 채널(`running:room:*`)은 받는 인스턴스의 대기 줄이 차면 진행·콤보·supersede 메시지를 버린다([msa/running-session-service/migration.md](msa/running-session-service/migration.md) 「선행 수정 F1–F9」 F7). 그래서 keep-alive·전송 실패·타임아웃이 마지막 정리를 맡는다.
- **테스트**: 단위·통합 테스트는 위 세 경우의 메모리 상태를 고정한다. 기본 E2E 스택(CI 포함)은 앱 컨테이너가 한 대라 1·3번만 재현되고 `MultiInstanceE2eTest`는 건너뛴다. 2번(다른 인스턴스)과 인스턴스를 넘는 상태(끝내기 임대·재기동 뒤 예약 복구)는 `E2E_MULTI_INSTANCE=true bash e2e_test/run-e2e.sh`로 두 번째 인스턴스를 함께 띄워 `MultiInstanceE2eTest`로 본다. CI에는 넣지 않으므로 인스턴스 메모리·서버 사이 상태를 바꾼 PR은 로컬에서 돌리고 결과를 PR 테스트 내용에 적는다([msa/decisions.md](msa/decisions.md) D-86). 돌리지 않았으면 단위·통합으로 덮고 그 한계를 적는다.

## DDD 규칙

- **애그리거트 루트**: 루트만 외부에 노출한다. `User`가 `OauthUser`·`UserOnboarding`을 내부에 들고, 포트는 루트 단위로 저장·조회한다.
- **애그리거트 행위**: 애그리거트가 스스로 불변식을 지킨다. 상태는 `linkOauth`·`completeOnboarding`처럼 의도가 드러나는 메서드로만 바꾸고, 위반 시 도메인 예외를 던진다. 생성 방식이 여럿이면 정적 팩토리(`User.registerWithOauth`)로 구분한다.
- **VO**: 식별자·이메일·닉네임처럼 의미 있는 값은 원시 타입 대신 `record`로 만들어 불변·값 동등성을 강제하고 생성자에서 검증한다. 고정된 값 집합은 `enum`(`Gender`·`Provider`)으로 둔다. Request DTO의 Bean Validation과 VO 검증은 목적(400 노출 / 불변식)이 다르므로 합치지 않고, VO를 정본으로 함께 고친다. Request DTO에 커스텀 제약(`ConstraintValidator`)을 만들지 않고, 내장 제약으로 안 되는 검증은 `@AssertTrue`로 쓴다.
- **한 도메인 패키지에 애그리거트가 여럿일 수 있다**: 패키지는 개념이 어디에 속하는지로 정하고, 애그리거트 경계는 잠금·로딩 범위로 정한다 — 둘은 따로다. `running/room`의 `RunningRoomChat`은 방에서만 생기는 개념이라 방과 같은 패키지에 두지만, `RunningRoom`이 들고 있지 않은 **별도 애그리거트**다(방은 `RunningRoomId`로만 가리킨다). 방에 넣으면 채팅 한 건마다 방 행을 잠그고 방을 불러올 때 채팅 전체가 딸려 와, 대기방의 참가·이탈과 채팅이 서로 잠금을 기다린다. 같은 패키지의 `RoomSession`·`RoomInvitation`은 방이 들고 함께 잠그는 내부 엔티티다.
- **애그리거트 간 참조**: 객체는 ID로 참조한다(*Reference by Identity*). DB FK 여부는 수명주기와 삭제 정책에 따라 [erd.md](erd.md)를 따르며, 독립적인 논리 참조는 앱에서 무결성을 관리한다. 애그리거트 내부는 객체 참조와 FK를 사용한다.
- **예외 구분**: VO 검증·애그리거트 불변식 위반은 `domain/`, 외부 확인이 필요한 실패(중복·조회·인증·연동)는 `application/`에 둔다. 두 레이어에 동명 `BusinessException`·`ErrorCode`가 있으니 import 시 확인한다.

## 구현 스타일 기준

기존 구현을 참고할 때는 `application/auth/command/signup`·`login` 패키지가 기준이다.

현재의 리팩터링 예외는 아래 범위에만 적용한다. 새 의존을 추가하거나 기존 예외 범위를 넓히는 근거로 삼지 않는다.

- **security·WebSocket 직접 참조**: 현재 허용하는 import는 `SecurityConfig` → `JwtAuthenticationEntryPoint`·`JwtAccessDeniedHandler`, `JwtAuthenticationEntryPoint` → `BlockedTokenValidator`·`ExpiredTokenValidator`, `WebSocketConfig` → `JwtHandshakeInterceptor`·`RunningWebSocketHandler`뿐이다.
- **`UserOnboarding` 별도 영속화**: `ExistsOnboardingPort`의 별도 존재 확인, `CompleteOnboardingHandler` → `SaveOnboardingPort.saveOnboarding(UserOnboarding)` → `UserPersistenceAdapter`의 별도 저장, `UserPersistenceAdapter.toDomain(UserJpaEntity)`가 `UserOnboarding`을 복원하지 않는 현재 흐름만 허용한다.
- **`delete_users` 보관 만료 처리**: `RedactDeletedUserPort.redact` → `UserPersistenceAdapter`가 `DeletedUser`를 복원하지 않고 `email`·`nickname`을 직접 비우는 현재 흐름만 허용한다. 스냅샷은 탈퇴 시점의 불변 기록이고 만료 제거는 보관 정책 집행이라 애그리거트 상태 전이로 보지 않는다. `delete_users`를 도메인으로 읽는 유스케이스가 생기면 이 예외는 유지할 수 없다.
