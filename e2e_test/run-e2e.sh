#!/usr/bin/env bash
# 배포될 도커 이미지를 그대로 띄우고 E2E를 돌린 뒤 반드시 정리한다.
# 로컬과 GitHub Actions가 같은 경로를 타도록 양쪽 모두 이 스크립트만 부른다.
set -Eeuo pipefail
E2E_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
COMPOSE_FILE="${E2E_DIR}/compose.yml"
# 래퍼는 새로 만들지 않고 running-service 것을 빌려 쓴다
GRADLEW="$(dirname "${E2E_DIR}")/running-service/gradlew"
# compose의 ${E2E_IMAGE} 치환은 셸 환경변수만 읽는다 (.env.test는 컨테이너 안으로만 들어간다).
# CI는 워크플로가 ECR 태그를 넣어주고, 로컬은 직접 빌드한 기본 태그로 떨어진다.
export E2E_IMAGE="${E2E_IMAGE:-runiverse-backend:e2e}"
# 세션은 별도 저장소(runiverse-running-session-backend)의 main이 올린 이미지를 받는다.
# 고치는 중인 세션을 보려면 그 저장소에서 빌드한 태그를 넣는다
export E2E_SESSION_IMAGE="${E2E_SESSION_IMAGE:-ghcr.io/swm-teambruteforce/running-session-service:latest}"
# 테스트 코드가 읽을 값 — 여기서 한 번만 정하고 아래 헬스체크와 공유한다.
# 경로 프록시(8000)로 들어간다 — 운영처럼 길을 나누는 앞단을 거쳐도 기존 E2E가 그대로 통과해야 한다(M1)
export E2E_BASE_URL="${E2E_BASE_URL:-http://localhost:8000/api/v1}"
export E2E_APP_CONTAINER="${E2E_APP_CONTAINER:-runiverse-e2e-app}"
# 구성 — SESSION(기본)은 두 앱 · 러닝 DB · 세션 Redis · 두 커넥터에 엔진 스위치 SESSION,
# LEGACY는 지금 운영 모양(세션 앱 없음 · 러닝 WS도 메인 · 메인 커넥터만 · 결과 · 정리 완료 구독 꺼짐)에 스위치 LEGACY.
# 테스트도 이 값을 읽어 한 구성에서만 도는 것을 고른다(@SessionEngineOnly · @LegacyEngineOnly)
export E2E_ENGINE="${E2E_ENGINE:-SESSION}"
case "${E2E_ENGINE}" in
  SESSION)
    # 비우면 compose up이 기본 서비스를 모두 띄운다
    readonly SERVICES=()
    export E2E_CONNECTORS="main-outbox running-outbox"
    export E2E_MAIN_SESSION_LISTENERS="true"
    ;;
  LEGACY)
    readonly SERVICES=(postgres redis localstack kafka kafka-init connect app proxy-legacy)
    export E2E_CONNECTORS="main-outbox"
    export E2E_MAIN_SESSION_LISTENERS="false"
    ;;
  *)
    echo "E2E_ENGINE은 SESSION 또는 LEGACY입니다. (${E2E_ENGINE})" >&2
    exit 2
    ;;
esac
# true면 두 번째 인스턴스(8081)를 띄워 MultiInstanceE2eTest까지 돌린다 — 기본은 한 대
readonly MULTI_INSTANCE="${E2E_MULTI_INSTANCE:-false}"
readonly SECOND_BASE_URL="http://localhost:8081/api/v1"
# 세션은 프록시가 아직 보내지 않는다(M1) — 기동만 직접 확인한다
readonly SESSION_BASE_URL="http://localhost:8090/api/v1"
readonly SECOND_SESSION_BASE_URL="http://localhost:8091/api/v1"
readonly STARTUP_RETRIES=60
readonly STARTUP_INTERVAL=2
# compose 파일 안의 ${RUNNING_DB_*} 치환도 .env.test로 푼다 — 컨테이너 env_file과 같은 값이다
compose() {
  docker compose --file "${COMPOSE_FILE}" --env-file "${E2E_DIR}/.env.test" "$@"
}

# 앱의 health가 응답할 때까지 기다린다 — 컨테이너가 이미 죽었으면 더 기다리지 않는다
wait_for_app() {
  local health_url="$1/actuator/health" container="$2"
  echo "===== 앱 기동 대기 (${health_url}) ====="
  for attempt in $(seq 1 "${STARTUP_RETRIES}"); do
    if curl --fail --silent --output /dev/null "${health_url}"; then
      echo "앱이 응답합니다. (${attempt}회차)"
      return 0
    fi
    if [ "$(docker inspect --format '{{.State.Running}}' "${container}" 2>/dev/null)" != "true" ]; then
      echo "앱 컨테이너가 실행 중이 아닙니다. (${container})" >&2
      exit 1
    fi
    sleep "${STARTUP_INTERVAL}"
  done
  echo "앱이 ${STARTUP_RETRIES}회 시도 안에 기동되지 않았습니다. (${container})" >&2
  exit 1
}
# 커넥터는 등록 뒤 비동기로 뜬다 — 슬롯이 생기기 전에 쓴 아웃박스 행은 읽지 않으므로(snapshot no_data) 둘 다 RUNNING일 때까지 기다린다
wait_for_connectors() {
  local name state
  for name in ${E2E_CONNECTORS}; do
    name="e2e-${name}"
    for _ in $(seq 1 "${STARTUP_RETRIES}"); do
      state="$(compose exec -T connect curl --silent "http://localhost:8083/connectors/${name}/status" \
        | grep -o '"tasks":\[{"id":0,"state":"[A-Z]*"' | grep -o '[A-Z]*"$' | tr -d '"' || true)"
      if [ "${state}" = "RUNNING" ]; then
        continue 2
      fi
      if [ "${state}" = "FAILED" ]; then
        echo "커넥터가 실패했습니다. (${name})" >&2
        compose exec -T connect curl --silent "http://localhost:8083/connectors/${name}/status" >&2 || true
        exit 1
      fi
      sleep "${STARTUP_INTERVAL}"
    done
    echo "커넥터가 ${STARTUP_RETRIES}회 시도 안에 뜨지 않았습니다. (${name})" >&2
    exit 1
  done
}
# 실패해도 컨테이너를 남기지 않되, 지우기 전에 원인 파악용 로그를 뽑는다
cleanup() {
  local status=$?
  if [ "${status}" -ne 0 ]; then
    echo "===== 실패 — 앱 로그 (마지막 200줄) =====" >&2
    compose logs --tail 200 app >&2 || true
    echo "===== 실패 — 세션 로그 (마지막 100줄) =====" >&2
    compose logs --tail 100 session proxy proxy-legacy >&2 || true
    echo "===== 실패 — Kafka Connect 로그 (마지막 100줄) =====" >&2
    compose logs --tail 100 connect >&2 || true
    if [ "${MULTI_INSTANCE}" = "true" ]; then
      echo "===== 실패 — 두 번째 인스턴스 로그 (마지막 200줄) =====" >&2
      compose --profile multi logs --tail 200 app2 >&2 || true
      echo "===== 실패 — 두 번째 세션 로그 (마지막 100줄) =====" >&2
      compose --profile multi logs --tail 100 session2 >&2 || true
    fi
  fi
  compose --profile multi --profile cdc --profile legacy down --volumes --remove-orphans >/dev/null 2>&1 || true
  # 정리 결과가 아니라 원래 실패 원인의 종료 코드를 돌려줘야 CI가 빨간불이 된다
  exit "${status}"
}
trap cleanup EXIT
echo "===== E2E 스택 기동 (${E2E_ENGINE} · ${E2E_IMAGE}) ====="
# 로컬에 남은 옛 latest로 돌지 않게 먼저 받는다
if [ "${E2E_ENGINE}" = "SESSION" ] && [[ "${E2E_SESSION_IMAGE}" == ghcr.io/* ]]; then
  docker pull --quiet "${E2E_SESSION_IMAGE}"
fi
# --wait: postgres·redis의 healthcheck가 통과할 때까지 블로킹한다
compose up --detach --wait "${SERVICES[@]}"
# 앱 이미지(temurin jre)에 curl이 있다고 보장할 수 없어 준비 확인은 호스트에서 한다
wait_for_app "${E2E_BASE_URL}" "${E2E_APP_CONTAINER}"
if [ "${E2E_ENGINE}" = "SESSION" ]; then
  wait_for_app "${SESSION_BASE_URL}" "runiverse-e2e-session"
fi
# 두 번째 인스턴스는 첫 인스턴스가 스키마를 만든 뒤에 띄운다 — 기동 때 예약 복구가 테이블을 읽는다
if [ "${MULTI_INSTANCE}" = "true" ]; then
  echo "===== 두 번째 인스턴스 기동 ====="
  compose --profile multi up --detach --no-deps app2
  wait_for_app "${SECOND_BASE_URL}" "runiverse-e2e-app2"
  export E2E_SECOND_BASE_URL="${SECOND_BASE_URL}"
  # 두 번째 세션도 첫 세션이 표를 만든 뒤에 띄운다
  if [ "${E2E_ENGINE}" = "SESSION" ]; then
    compose --profile multi up --detach --no-deps session2
    wait_for_app "${SECOND_SESSION_BASE_URL}" "runiverse-e2e-session2"
    export E2E_SECOND_SESSION_DIRECT_URL="${SECOND_SESSION_BASE_URL}"
  fi
fi
# 운영처럼 앱 버전 행은 SQL로 넣는다 — 테이블은 앱이 기동하며 만든다.
# 실패를 삼키면 테스트가 엉뚱한 500으로 깨지므로 SQL 오류에서 바로 멈춘다
echo "===== 앱 버전 시드 ====="
compose exec -T postgres psql --quiet --username=runiverse --dbname=runiverse_e2e \
  --set ON_ERROR_STOP=1 --file=- < "${E2E_DIR}/sql/app-versions.sql"
# 러닝 세션 분리(M2) — 하트비트 표와 엔진 스위치(E2E_ENGINE)를 넣고, 표가 생긴 뒤에야 커넥터를 등록한다
echo "===== 메인 CDC 준비 · 엔진 스위치 (${E2E_ENGINE}) ====="
compose exec -T postgres psql --quiet --username=runiverse --dbname=runiverse_e2e \
  --set ON_ERROR_STOP=1 --set engine="${E2E_ENGINE}" --file=- < "${E2E_DIR}/sql/main-cdc.sql"
compose run --rm --no-deps connect-init
wait_for_connectors
echo "===== E2E 테스트 실행 ====="
"${GRADLEW}" --project-dir "${E2E_DIR}" test --no-daemon "$@"
