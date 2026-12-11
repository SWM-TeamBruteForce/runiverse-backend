#!/bin/sh
# Kafka Connect가 뜨면 e2e_test/kafka/connectors/*.json을 등록하고 끝난다.
# PUT …/config라 이미 있으면 설정만 바꾼다 — 다시 돌려도 같다.
# 비밀값은 JSON에 없다 — ${env:…}를 Connect가 자기 환경 변수(.env.test)에서 푼다
set -eu

CONNECT_URL="${CONNECT_URL:-http://connect:8083}"
CONNECTOR_DIR="${CONNECTOR_DIR:-/connectors}"
# 등록할 커넥터 이름(파일 이름에서 .json 뺀 것) — 옛 엔진 구성은 러닝 DB가 없어 메인 것만 넘긴다
CONNECTORS="${CONNECTORS:-main-outbox running-outbox}"
RETRIES=60

echo "===== Kafka Connect 기동 대기 (${CONNECT_URL}) ====="
i=0
until curl --silent --fail --output /dev/null "${CONNECT_URL}/connectors"; do
  i=$((i + 1))
  if [ "${i}" -ge "${RETRIES}" ]; then
    echo "Kafka Connect가 ${RETRIES}번 안에 뜨지 않았습니다." >&2
    exit 1
  fi
  sleep 2
done

for connector in ${CONNECTORS}; do
  file="${CONNECTOR_DIR}/${connector}.json"
  name="e2e-${connector}"
  echo "===== 커넥터 등록: ${name} ====="
  curl --silent --show-error --fail \
    --request PUT \
    --header "Content-Type: application/json" \
    --data @"${file}" \
    "${CONNECT_URL}/connectors/${name}/config" > /dev/null
done

echo "===== 커넥터 등록 끝 ====="
