#!/usr/bin/env bash
# 회차 사이 DB 정리 — v2 시드와 회차가 만든 것을 지우고 VACUUM ANALYZE한다. 무결성 검사를 마친 뒤 돌린다.
# 사용: RDS_HOST=<메인 RDS> [RUNNING_DB_HOST=<러닝 RDS>] ./reset-v2.sh
# B2는 RUNNING_DB_HOST까지 준다. Redis FLUSHALL은 따로 한다(SETUP.md). 비밀번호는 ~/.pgpass에서 읽는다.
set -Eeuo pipefail

SQL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../sql" && pwd)"
: "${RDS_HOST:?RDS_HOST(메인 RDS 엔드포인트)를 지정하세요}"
DB_USER="${DB_USER:-admin_dev}"

run_psql() {
  local host="$1" name="$2"
  shift 2
  sudo docker run --rm -v "${SQL_DIR}:/sql:ro" -v "${HOME}/.pgpass:/root/.pgpass:ro" postgres:16-alpine \
    psql "host=${host} port=5432 user=${DB_USER} dbname=${name} sslmode=require" "$@"
}

if [ -n "${RUNNING_DB_HOST:-}" ]; then
  run_psql "${RUNNING_DB_HOST}" "${RUNNING_DB_NAME:-runiverse_running_session}" -f /sql/cleanup-v2-session.sql -c 'VACUUM ANALYZE'
fi
run_psql "${RDS_HOST}" "${DB_NAME:-runiverse}" -f /sql/cleanup-v2.sql -c 'VACUUM ANALYZE'
