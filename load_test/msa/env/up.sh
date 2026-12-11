#!/usr/bin/env bash
# 측정 전용 Kafka EC2에서 실행 — 두 단계다. 앱이 표를 만든 뒤에야 커넥터가 붙는다(publication이 아웃박스 표를 가리킨다).
#   INFRA_IP=<이 서버 사설 IP> ./up.sh            1. Kafka · 토픽 · Connect · 날씨 스텁
#   (앱 두 대를 띄우고 main-cdc.sql을 돌린다 — SETUP.md)
#   INFRA_IP=<이 서버 사설 IP> ./up.sh connectors  2. 커넥터 둘 등록, RUNNING일 때까지 확인
set -Eeuo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
: "${INFRA_IP:?INFRA_IP(이 서버의 사설 IP — 앱이 붙는 주소)를 지정하세요}"
export INFRA_IP
[ -s .env ] || { echo ".env가 없습니다 — .env.example을 복사해 채우세요" >&2; exit 1; }
CONNECT_URL=http://localhost:8083

if [ "${1:-}" != "connectors" ]; then
  docker compose up --detach --wait kafka
  docker compose up --detach topics connect weather-stub
  exit 0
fi

for _ in $(seq 60); do
  curl -sf -o /dev/null "${CONNECT_URL}/connectors" && break
  sleep 2
done
for file in connectors/*.json; do
  name="loadtest-$(basename "${file}" .json)"
  curl -sS --fail-with-body -o /dev/null -X PUT -H 'Content-Type: application/json' \
    --data @"${file}" "${CONNECT_URL}/connectors/${name}/config"
  state=""
  for _ in $(seq 30); do
    state="$(curl -s "${CONNECT_URL}/connectors/${name}/status" | grep -o '"id":0,"state":"[A-Z]*"' | grep -o '[A-Z]*"$' | tr -d '"' || true)"
    [ "${state}" = "RUNNING" ] || [ "${state}" = "FAILED" ] && break
    sleep 2
  done
  echo "${name}: ${state:-응답 없음}"
  if [ "${state}" != "RUNNING" ]; then
    curl -s "${CONNECT_URL}/connectors/${name}/status" | head -c 1500 >&2
    exit 1
  fi
done
