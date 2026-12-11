#!/usr/bin/env bash
# k6 호스트에서 실행 — 합친 회차(SC10 → 회복 → SC9) 한 번을 돌리고 원시 자료를 한 폴더에 남긴다.
# 사용: RUN_ID=<n> L60=<rps> APP_HOSTS=<ip:8080,…> [REST_HOSTS=<ip:8080,…>] ./run-combined.sh
#
# 남기는 것 (RESULT_DIR/run<RUN_ID>-<UTC 시각>/):
#   raw.csv.gz     k6 원시 결과(밀리초 시각) — analyze/combined.py의 입력
#   summary.json   k6 요약(--summary-export)
#   console.log    k6 콘솔 출력
#   meta.env       회차 설정 · k6 이미지 digest · 하네스 git sha · start/T0/end — 비밀값은 넣지 않는다
#   dumps.log      스레드 덤프 명령과 시각(덤프 본문은 앱 로그에 찍힌다 — 앱 로그를 함께 보관한다)
#
# 환경 변수
#   필수  RUN_ID, L60, APP_HOSTS
#   선택  REST_HOSTS(없으면 APP_HOSTS), RECOVERY_EXTRA_MIN, TIME_SCALE(로컬 스모크만), PROM_HOST(remote write),
#         JWT_FILE(기본 ~/k6/.jwt), RESULT_DIR(기본 ~/k6/results), K6_IMAGE(기본 grafana/k6:0.54.0),
#         ALLOW_CIDR(기본 10.0.0.0/8, 쉼표로 여럿), ALLOW_LOCAL(true면 localhost · 127.0.0.1 허용),
#         DUMP_CMD(스레드 덤프 명령 틀 — {host} · {port} · {target}을 바꿔 넣는다. 예: ssh {host} sudo docker kill --signal=QUIT runiverse-backend)
#         그 밖에 combined.js가 읽는 값(ROOMS · FINISH_ROOMS · PROBE_ROOMS · VIEWERS · OVERLOAD_MULT · STATUS_RPS · MAXVUS_* · APP_VERSION …)은 그대로 넘긴다
# 대상은 측정 VPC 사설 대역만 허용한다(PREREG 「실행 규칙」 20) — 이름(도메인)은 받지 않는다.
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
LOAD_TEST_DIR="$(cd "${SCRIPT_DIR}/../.." && pwd)"
SCENARIO="msa/k6/scenarios/combined.js"

: "${RUN_ID:?RUN_ID를 지정하세요}"
: "${L60:?L60(rps, SC0에서 얼린 값)을 지정하세요}"
: "${APP_HOSTS:?APP_HOSTS(WS 대상 ip:port, 쉼표로 여럿)를 지정하세요}"
REST_HOSTS="${REST_HOSTS:-${APP_HOSTS}}"
JWT_FILE="${JWT_FILE:-${HOME}/k6/.jwt}"
RESULT_DIR="${RESULT_DIR:-${HOME}/k6/results}"
K6_IMAGE="${K6_IMAGE:-grafana/k6:0.54.0}"
ALLOW_CIDR="${ALLOW_CIDR:-10.0.0.0/8}"
ALLOW_LOCAL="${ALLOW_LOCAL:-false}"
DUMP_CMD="${DUMP_CMD:-}"
# 스레드 덤프 시각 — T0 기준 초(PREREG 「합친 회차」)
DUMP_OFFSETS=(3 15)
# combined.js · lib가 읽는 값 — 설정된 것만 k6에 넘기고 meta에 적는다
PASS_VARS=(RUN_ID L60 APP_HOSTS REST_HOSTS ROOMS FINISH_ROOMS PROBE_ROOMS VIEWERS TIME_SCALE RECOVERY_EXTRA_MIN
           OVERLOAD_MULT STATUS_RPS MAXVUS_L60 MAXVUS_OVERLOAD MISS_AFTER_MS WS_PATH APP_PLATFORM APP_VERSION
           RECORDS_FROM RECORDS_TO SEARCH_Q SKIP_CARD JWT_ISSUER JWT_AUDIENCE JWT_TTL_SECONDS TZ_OFFSET_MINUTES)

# sudo 없이 docker를 쓸 수 있으면 그대로, 아니면 sudo
if docker info >/dev/null 2>&1; then
  DOCKER=(docker)
else
  DOCKER=(sudo --preserve-env=JWT_SECRET docker)
fi

# ---- 대상 주소 검사 ----
ip_to_int() {
  local IFS=. a b c d
  read -r a b c d <<<"$1"
  echo $(((a << 24) + (b << 16) + (c << 8) + d))
}

is_ipv4() {
  [[ "$1" =~ ^([0-9]{1,3})\.([0-9]{1,3})\.([0-9]{1,3})\.([0-9]{1,3})$ ]] || return 1
  local octet
  for octet in "${BASH_REMATCH[@]:1}"; do
    [ "${octet}" -le 255 ] || return 1
  done
}

in_allowed_cidr() {
  local ip="$1" cidr net bits mask
  local IFS=,
  for cidr in ${ALLOW_CIDR}; do
    net="${cidr%/*}"
    bits="${cidr#*/}"
    mask=$(((0xFFFFFFFF << (32 - bits)) & 0xFFFFFFFF))
    if [ $(($(ip_to_int "${ip}") & mask)) -eq $(($(ip_to_int "${net}") & mask)) ]; then
      return 0
    fi
  done
  return 1
}

check_target() {
  local target="$1" host="${1%:*}"
  if [ "${host}" = "localhost" ] || [ "${host}" = "127.0.0.1" ]; then
    if [ "${ALLOW_LOCAL}" = "true" ]; then
      return 0
    fi
    echo "로컬 대상(${target})은 ALLOW_LOCAL=true일 때만 허용합니다" >&2
    exit 1
  fi
  if ! is_ipv4 "${host}"; then
    echo "대상은 IPv4 주소만 받습니다: ${target}" >&2
    exit 1
  fi
  if ! in_allowed_cidr "${host}"; then
    echo "대상 ${target}이 허용 대역(${ALLOW_CIDR}) 밖입니다 — 운영을 겨누지 않는다(규칙 20)" >&2
    exit 1
  fi
}

IFS=, read -r -a APP_LIST <<<"${APP_HOSTS}"
IFS=, read -r -a REST_LIST <<<"${REST_HOSTS}"
# 스레드 덤프 대상 — 앱 · 메인 인스턴스 모두(중복 제거)
DUMP_TARGETS=()
for target in "${APP_LIST[@]}" "${REST_LIST[@]}"; do
  target="${target// /}"
  [ -n "${target}" ] || continue
  check_target "${target}"
  if [[ ! " ${DUMP_TARGETS[*]-} " =~ " ${target} " ]]; then
    DUMP_TARGETS+=("${target}")
  fi
done
if [ -n "${PROM_HOST:-}" ]; then
  check_target "${PROM_HOST}:9090"
fi

if [ ! -s "${JWT_FILE}" ]; then
  echo "${JWT_FILE}이 없습니다 — RUNBOOK의 준비 단계를 먼저 하세요" >&2
  exit 1
fi

# ---- 결과 폴더 · 이미지 ----
OUT="${RESULT_DIR}/run${RUN_ID}-$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "${OUT}"
if ! "${DOCKER[@]}" image inspect "${K6_IMAGE}" >/dev/null 2>&1; then
  "${DOCKER[@]}" pull --quiet "${K6_IMAGE}" >/dev/null
fi
K6_DIGEST="$("${DOCKER[@]}" image inspect --format '{{join .RepoDigests ","}}' "${K6_IMAGE}")"
if [ -z "${K6_DIGEST}" ]; then
  echo "${K6_IMAGE}의 digest를 알 수 없습니다 — 레지스트리에서 받은 이미지만 씁니다(규칙 17)" >&2
  exit 1
fi
HARNESS_SHA="$(git -C "${LOAD_TEST_DIR}" rev-parse HEAD 2>/dev/null || echo unknown)"
HARNESS_DIRTY="$(git -C "${LOAD_TEST_DIR}" status --porcelain -- msa 2>/dev/null | wc -l | tr -d ' ')"

META="${OUT}/meta.env"
{
  echo "RUN_ID=${RUN_ID}"
  for name in "${PASS_VARS[@]}"; do
    if [ -n "${!name:-}" ]; then
      echo "${name}=${!name}"
    fi
  done
  echo "PROM_HOST=${PROM_HOST:-}"
  echo "ALLOW_CIDR=${ALLOW_CIDR}"
  echo "ALLOW_LOCAL=${ALLOW_LOCAL}"
  echo "DUMP_CMD=${DUMP_CMD}"
  echo "K6_IMAGE=${K6_IMAGE}"
  echo "K6_IMAGE_DIGEST=${K6_DIGEST}"
  echo "HARNESS_GIT_SHA=${HARNESS_SHA}"
  # 0이 아니면 커밋하지 않은 하네스로 돌았다 — 측정 회차에서는 0이어야 한다
  echo "HARNESS_DIRTY_FILES=${HARNESS_DIRTY}"
  echo "K6_HOST=$(hostname)"
  echo "LAUNCHED_AT=$(date -u +%Y-%m-%dT%H:%M:%S.%3NZ)"
} >"${META}"

# ---- k6 ----
JWT_SECRET="$(cat "${JWT_FILE}")"
export JWT_SECRET
ENV_ARGS=(-e JWT_SECRET -e K6_CSV_TIME_FORMAT=unix_milli)
for name in "${PASS_VARS[@]}"; do
  if [ -n "${!name:-}" ]; then
    ENV_ARGS+=(-e "${name}=${!name}")
  fi
done
OUT_ARGS=(--out "csv=/results/raw.csv.gz")
if [ -n "${PROM_HOST:-}" ]; then
  ENV_ARGS+=(-e "K6_PROMETHEUS_RW_SERVER_URL=http://${PROM_HOST}:9090/api/v1/write"
             -e "K6_PROMETHEUS_RW_TREND_AS_NATIVE_HISTOGRAM=true")
  OUT_ARGS+=(--out experimental-prometheus-rw)
fi

echo "합친 회차: run_id=${RUN_ID} L60=${L60} app=${APP_HOSTS} rest=${REST_HOSTS} scale=${TIME_SCALE:-1}" \
     "extra=${RECOVERY_EXTRA_MIN:-0} → ${OUT}"

CONSOLE="${OUT}/console.log"
: >"${CONSOLE}"
set +e
"${DOCKER[@]}" run --rm --network host \
  --user "$(id -u):$(id -g)" \
  -v "${LOAD_TEST_DIR}:/scripts:ro" \
  -v "${OUT}:/results" \
  "${ENV_ARGS[@]}" \
  "${K6_IMAGE}" run "${OUT_ARGS[@]}" \
  --summary-export /results/summary.json "/scripts/${SCENARIO}" >"${CONSOLE}" 2>&1 &
K6_PID=$!
set -e
tail -n +1 -F --pid "${K6_PID}" "${CONSOLE}" 2>/dev/null &
TAIL_PID=$!

# ---- T0 찾기 · 스레드 덤프 ----
# setup이 찍는 한 줄: [회차] run_id=… start=<ISO> T0=<ISO> end=<ISO>
LINE=""
while kill -0 "${K6_PID}" 2>/dev/null; do
  LINE="$(grep -m1 -o '\[회차\][^"]*' "${CONSOLE}" || true)"
  [ -n "${LINE}" ] && break
  sleep 0.2
done
DUMP_PIDS=()
if [ -n "${LINE}" ]; then
  START="$(sed -E 's/.* start=([^ ]+).*/\1/' <<<"${LINE}")"
  T0="$(sed -E 's/.* T0=([^ ]+).*/\1/' <<<"${LINE}")"
  END="$(sed -E 's/.* end=([^ ]+).*/\1/' <<<"${LINE}")"
  printf 'START=%s\nT0=%s\nEND=%s\n' "${START}" "${T0}" "${END}" >>"${META}"
  t0_ms=$(($(date -d "${T0}" +%s%N) / 1000000))
  for offset in "${DUMP_OFFSETS[@]}"; do
    at_ms=$((t0_ms + offset * 1000))
    at_iso="$(date -u -d "@$((at_ms / 1000)).$(printf '%03d' $((at_ms % 1000)))" +%Y-%m-%dT%H:%M:%S.%3NZ)"
    if [ -z "${DUMP_CMD}" ]; then
      echo "[덤프] DUMP_CMD 없음 — T0+${offset}s = ${at_iso}에 인스턴스마다 직접 뜬다" | tee -a "${OUT}/dumps.log"
      continue
    fi
    (
      # 한 번에 길게 자면 벽시계가 움직일 때(WSL · NTP 보정) 초 단위로 늦는다 — 1초마다 벽시계를 다시 본다
      while :; do
        left_ms=$((at_ms - $(date +%s%N) / 1000000))
        [ "${left_ms}" -le 0 ] && break
        if [ "${left_ms}" -gt 1000 ]; then sleep 1; else sleep "0.$(printf '%03d' "${left_ms}")"; fi
      done
      for target in "${DUMP_TARGETS[@]}"; do
        cmd="${DUMP_CMD//\{target\}/${target}}"
        cmd="${cmd//\{host\}/${target%:*}}"
        cmd="${cmd//\{port\}/${target##*:}}"
        sent_ms=$(($(date +%s%N) / 1000000))
        if out="$(bash -c "${cmd}" 2>&1)"; then status=ok; else status="fail($?)"; fi
        echo "[덤프] T0+${offset}s target=${target} due=${at_iso} late_ms=$((sent_ms - at_ms)) ${status}" \
             "cmd=${cmd} ${out}" >>"${OUT}/dumps.log"
      done
    ) &
    DUMP_PIDS+=($!)
  done
else
  echo "[회차] 줄을 찾지 못했습니다 — T0를 모릅니다(setup 실패?)" >&2
fi

set +e
wait "${K6_PID}"
K6_EXIT=$?
set -e
for pid in "${DUMP_PIDS[@]}"; do
  wait "${pid}" || true
done
wait "${TAIL_PID}" 2>/dev/null || true

{
  echo "K6_EXIT=${K6_EXIT}"
  echo "FINISHED_AT=$(date -u +%Y-%m-%dT%H:%M:%S.%3NZ)"
} >>"${META}"
[ -f "${OUT}/dumps.log" ] && cat "${OUT}/dumps.log"
echo "결과: ${OUT} (k6 exit ${K6_EXIT})"
exit "${K6_EXIT}"
