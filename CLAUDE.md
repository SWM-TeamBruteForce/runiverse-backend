# CLAUDE.md

Runiverse 백엔드 — 원격 동반 러닝 플랫폼의 API 서버. 클라이언트는 Flutter 모바일 앱(안드로이드·iOS 모두 출시).

## 빌드 및 테스트

```bash
cd running-service
./gradlew test                                  # 전체 테스트
./gradlew test --tests '*JwtTokenAdapterTest'   # 단일 클래스 (패턴 매칭)
./gradlew bootRun                               # 앱 실행 (컨텍스트 경로: /api/v1)
```

- 로컬 실행은 설정값을 `.env`로 공급한다(spring-dotenv). 테스트는 스프링 컨텍스트를 띄우지 않아 `.env` 없이 돈다 — 대신 JPQL·DB 제약·설정 바인딩·실제 Jackson 설정은 테스트가 통과해도 검증된 게 아니다.
- 테스트는 Mockito javaagent로 실행된다(build.gradle의 `mockitoAgent`) — 테스트 JVM 옵션 수정 시 주의.
- 러닝 세션 서버는 별도 저장소다 — [runiverse-running-session-backend](https://github.com/SWM-TeamBruteForce/runiverse-running-session-backend). 메인과 이어지는 E2E는 이 저장소에 있다. `contracts/`(Kafka 계약 · 골든 트랙)는 두 저장소에 같은 복사본이 있다 — 한쪽을 고치면 다른 쪽도 같은 내용으로 고친다.
- 옛 러닝 엔진 경계 검사: `python3 .claude/skills/spec-check/scripts/check_legacy_engine.py` — 새 파일이 `running-service/legacy-engine.txt`의 클래스를 쓰면 실패한다(CI 관문).
- 동기 호출 검사: `python3 .claude/skills/spec-check/scripts/check_sync_calls.py` — HTTP 클라이언트를 쓰는 파일이 스크립트의 허용 목록(외부 API · 「동기 호출 허용 목록」 번호)에 없으면 실패한다(CI 관문).
- 골든 트랙: 끝내기 계산(옛 엔진)을 고치면 세션 저장소의 같은 클래스도 고친다. `GoldenTrackEquivalenceTest`가 `contracts/golden-tracks/`로 본다 — 기대값은 여기서만 만들고(`GOLDEN_UPDATE=true ./gradlew test --tests '*GoldenTrackEquivalenceTest' --rerun`) 세션 저장소에 복사한다.
- E2E는 `e2e_test/run-e2e.sh` — 배포 이미지(메인은 직접 빌드한 `runiverse-backend:e2e`, 세션은 별도 저장소가 올린 `ghcr.io/swm-teambruteforce/running-session-service:latest` — 고치는 중인 세션은 `E2E_SESSION_IMAGE`로 바꾼다)를 Docker로 띄워 경로 프록시(8000)를 거쳐 돌린다. 기본은 앱 한 대라 `MultiInstanceE2eTest`가 건너뛴다 — `E2E_MULTI_INSTANCE=true bash e2e_test/run-e2e.sh`면 두 번째 인스턴스(메인 8081 · 세션 8091, `JPA_DDL=none`)를 함께 띄워 돌린다. 러닝 세션 분리 인프라(러닝 DB · 세션 Redis · Kafka · Debezium)도 기본으로 떠 메인 → 세션 방 확정을 E2E가 본다(엔진 스위치를 `SESSION`으로 켠다 — `e2e_test/sql/main-cdc.sql`) — 개발할 때도 이 compose를 쓴다. `E2E_ENGINE=LEGACY`면 지금 운영 모양(세션 앱 · 러닝 DB · 세션 Redis 없음, 러닝 WS도 메인, 메인 커넥터만, 스위치 `LEGACY`)으로 돈다 — 한 구성에서만 도는 테스트는 `@SessionEngineOnly` · `@LegacyEngineOnly`, CI는 두 구성 모두 돌린다(D-133).

## 문서 인덱스 — 구현 전 반드시 해당 문서를 읽을 것

- `docs/architecture.md` — 클린 아키텍처 + DDD 레이어 규칙·구현 스타일 (코드 작성 전 필독)
- `docs/code-convention.md` — 네이밍·주석·테스트 규칙 / `docs/git-convention.md` — 커밋·브랜치·PR 규칙 / `docs/api-convention.md` — API 표면 규칙 (에러 포맷·페이지네이션·인증·단위 접미사)
- `docs/logging-convention.md` — 로그 메시지 형식·도메인 태그·레벨 기준·레이어별 규칙·금지 항목 (로그를 쓰거나 고칠 때 필독)
- `docs/metrics-convention.md` — 메트릭 이름·태그·계측 종류·기록 위치·노출 규칙 (메트릭을 만들거나 고칠 때 필독)
- `docs/operations/maintenance-checklist.md` — 앱 서버를 모두 내리는 작업(손 DDL·Redis 교체·긴급 점검)의 전·후 체크리스트 (배포 전 손으로 할 일이 생기면 여기에 추가)
- `docs/msa/` — 서비스 사이 구조(Kafka·아웃박스/inbox·CDC), 서비스별 설계(`running-session-service/`·`ai-server/`), 결정 기록·플랫폼·EKS (서비스 사이 이벤트·Kafka·인프라, 러닝 세션 분리 작업 때 필독, `README.md`부터 — 러닝 세션 분리의 진행 단계·다음 작업·막힌 것은 `running-session-service/README.md`)
- `load_test/msa/` — 러닝 세션 분리 검증 k6(2차 캠페인), 판정 기준은 `PREREG.md`에만
- `docs/api-spec.md` — API 명세 / `docs/erd.md` — DB 스키마 / `docs/feature-spec.md` — 기능 명세·도메인 제약
  - 자주 바뀐다 — 구현 전 다시 읽고, 코드와 어긋나면 사용자에게 확인한다.
  - 길다 — 통째로 읽지 말고 해당 기능의 섹션만 찾아 읽는다.

## 스킬 (`.claude/skills/`)

맥락에 맞으면 자동으로 적용되고, `/이름`으로 직접 부를 수도 있다.

- `usecase` — 명세 한 건을 전 레이어로 구현·확장 (구현 순서·레이어별 함정)
- `spec-check` — 문서끼리·문서↔구현 정합성과 레이어 규칙 점검 (`scripts/check_conventions.py`)

## 주의사항

- `BusinessException`·`ErrorCode`(sealed interface)·`UserErrorCode`가 domain(VO 검증)·application(유스케이스)에 같은 이름으로 존재 — import 시 레이어 확인.
- application 에러 코드는 도메인별 `*ErrorCode` enum과 `GlobalExceptionHandler.toStatus()`에 반드시 반영한다. 400 외 상태로 공개할 코드는 `ErrorExposurePolicy.EXPOSED_CODES`에도 넣는다 — 빠지면 컴파일·테스트를 통과해도 런타임에 500으로 마스킹된다. 의도적 비노출은 근거와 테스트를 남긴다.
- 도메인 예외는 500으로 응답한다 — 400으로 보여줄 검증은 Request DTO·경로 변수의 Bean Validation이 만든다.
- 운영은 ALB 뒤 다중 인스턴스다 — 인스턴스 메모리(연결·방 명부·구독)를 만들거나 바꾸면 같은 인스턴스 갈아타기·다른 인스턴스 재연결·늦은 종료 처리를 모두 따지고 테스트한다(`docs/architecture.md` 「다중 인스턴스」). 인스턴스 메모리나 서버 사이 상태(임대·예약·방 채널)를 바꿨으면 다중 인스턴스 E2E(`E2E_MULTI_INSTANCE=true`, 「빌드 및 테스트」)를 로컬에서 돌리고 결과를 PR 테스트 내용에 적는다 — CI는 앱 한 대만 띄워 이 회귀를 잡지 않는다(`docs/msa/decisions.md` D-86).
- `.env` 등 시크릿 파일은 절대 커밋하지 않고, 키 값은 출력 시 마스킹한다.
- 요청 없이 공개 API 계약(요청·응답 형식)이나 의존성(라이브러리)을 변경하지 않는다.
- 문제를 우회하는 해결 금지 — 테스트 약화·빈 catch·기능 삭제로 오류를 없애지 않는다.
