#!/usr/bin/env bash
# 테스트 서버에서 실행 — 합친 회차 규모만큼 러너 방과 보기 사용자를 테스트 RDS에 넣는다.
# 사용: RDS_HOST=<엔드포인트> ./seed-v2.sh <run_id> <rooms> <probe_rooms> <viewers>
#   rooms는 끝내기 방을 포함한 러너 방 수(k6 ROOMS), probe_rooms · viewers는 k6 PROBE_ROOMS · VIEWERS와 같아야 한다.
# 회차마다 cleanup-v2.sql로 먼저 지운다(PREREG 「실행 규칙」 14) — 이 스크립트는 지우지 않는다.
# B2(분리 뒤)는 RUNNING_DB_HOST=<러닝 DB 엔드포인트>를 더 준다 — 방 확정을 쓰고, 세션이 방을 다 받을 때까지 기다린다.
#   KAFKA_ENV(기본 test)는 앱의 KAFKA_ENV와 같아야 한다.
# DB_USER(admin_dev) · DB_NAME(runiverse) · RUNNING_DB_NAME(runiverse_running_session)은 다를 때만 준다.
# 비밀번호는 ~/.pgpass(host:5432:runiverse:admin_dev:<비밀번호>, chmod 600)에서 읽는다.
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SQL_DIR="$(dirname "${SCRIPT_DIR}")/sql"

if [ $# -ne 4 ]; then
  echo "사용: RDS_HOST=<엔드포인트> $0 <run_id> <rooms> <probe_rooms> <viewers>" >&2
  exit 1
fi
: "${RDS_HOST:?RDS_HOST(테스트 RDS 엔드포인트)를 지정하세요}"
RUN_ID="$1"
ROOMS="$2"
PROBE_ROOMS="$3"
VIEWERS="$4"

if [ ! -f "${HOME}/.pgpass" ]; then
  echo "~/.pgpass가 없습니다 — RUNBOOK의 준비 단계를 먼저 하세요" >&2
  exit 1
fi

DB_USER="${DB_USER:-admin_dev}"
DB_NAME="${DB_NAME:-runiverse}"
RUNNING_DB_NAME="${RUNNING_DB_NAME:-runiverse_running_session}"
KAFKA_ENV="${KAFKA_ENV:-test}"
RUNNING_DB_HOST="${RUNNING_DB_HOST:-}"
WAIT_SECONDS="${WAIT_SECONDS:-120}"

# 첫 인자는 DB 주소, 둘째는 DB 이름, 나머지는 psql 인자
run_psql() {
  local host="$1" name="$2"
  shift 2
  sudo docker run --rm \
    -v "${SQL_DIR}:/sql:ro" \
    -v "${HOME}/.pgpass:/root/.pgpass:ro" \
    postgres:16-alpine \
    psql "host=${host} port=5432 user=${DB_USER} dbname=${name} sslmode=require" "$@"
}

SEED_VARS=(-v run_id="${RUN_ID}" -v rooms="${ROOMS}" -v probe_rooms="${PROBE_ROOMS}")

echo "시드: run_id=${RUN_ID} rooms=${ROOMS} probe_rooms=${PROBE_ROOMS} runners=$(((ROOMS + PROBE_ROOMS) * 4)) viewers=${VIEWERS}"
run_psql "${RDS_HOST}" "${DB_NAME}" "${SEED_VARS[@]}" -v viewers="${VIEWERS}" -f /sql/seed-v2.sql

[ -n "${RUNNING_DB_HOST}" ] || exit 0

echo "방 확정: env=${KAFKA_ENV}"
run_psql "${RDS_HOST}" "${DB_NAME}" "${SEED_VARS[@]}" -v kafka_env="${KAFKA_ENV}" -f /sql/seed-v2-confirm.sql

# 세션이 방을 다 받아 출발시켜야 k6를 돌릴 수 있다 — 덜 왔으면 커넥터 · 컨슈머를 본다
WANT=$((ROOMS + PROBE_ROOMS))
FIRST=$((900000000 + RUN_ID * 10000))
DEADLINE=$((SECONDS + WAIT_SECONDS))
while :; do
  GOT="$(run_psql "${RUNNING_DB_HOST}" "${RUNNING_DB_NAME}" -tAc \
    "SELECT count(*) FROM running_rooms WHERE status = 'STARTED' AND running_room_id BETWEEN ${FIRST} AND $((FIRST + WANT - 1))")"
  if [ "${GOT}" = "${WANT}" ]; then
    echo "세션이 방 ${GOT}개를 모두 받아 출발시켰습니다"
    exit 0
  fi
  if [ "${SECONDS}" -ge "${DEADLINE}" ]; then
    echo "세션이 방을 다 받지 못했습니다(${GOT}/${WANT}) — 커넥터 상태와 세션 로그를 보세요" >&2
    exit 1
  fi
  sleep 3
done
