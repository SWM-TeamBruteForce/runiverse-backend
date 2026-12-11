// 합친 회차 — SC10 → 회복 → SC9 (PREREG 「합친 회차」, D-95).
//
// [0–4분]   러너 연결(판정 안 함 — 3분에 걸쳐 방 단위로 퍼뜨린다)
// [4–7분]   러너만                    phase=runners_only
// [7–12분]  REST L60                 phase=pre_spike   (SC10 급증 전)
// [12–13분] 5 × L60까지 올림          phase=ramp
// [13–15분] 5 × L60 유지              phase=overload    (SC10 과부하)
// [15–19분] L60                      phase=recovery    (마지막 1분이 회복 관문)
// [19–24분] L60                      phase=pre_burst   (SC9 몰림 전)
// T0 = 24분: 끝내기 러너가 0–300 ms 안에 RUNNING_FINISH(forced=true)
// [T0, T0+W1]                        phase=w1
// [W1 끝, T0+180초]                   phase=w2
// [T0+3분, T0+10분]                   phase=after       (보고만)
//
// RECOVERY_EXTRA_MIN을 주면 회복 창과 T0가 그만큼 뒤로 밀린다 — 관문 실패로 다시 돌 때 쓴다.
// TIME_SCALE은 로컬 스모크용(예: 0.1이면 3.4분 회차) — 측정 회차에서는 쓰지 않는다.
//
// 필수: JWT_SECRET, RUN_ID, L60(rps, SC0에서 얼린 값)
// 선택: APP_HOSTS(WS), REST_HOSTS(REST, 없으면 APP_HOSTS — 프로브는 둘을 합친 주소 전부), ROOMS(250), FINISH_ROOMS(100),
//       PROBE_ROOMS(10), OVERLOAD_MULT(5), STATUS_RPS(4), MAXVUS_L60, MAXVUS_OVERLOAD, VIEWERS

import exec from 'k6/execution';
import { runRunner } from '../lib/runner.js';
import { probeHosts, probeLight, probeReadiness, restHosts, restMix, restStatus } from '../lib/rest.js';

const JWT_SECRET = __ENV.JWT_SECRET;
const RUN_ID = Number(__ENV.RUN_ID || 1);
const L60 = Number(__ENV.L60 || 0);
const OVERLOAD_MULT = Number(__ENV.OVERLOAD_MULT || 5);
const STATUS_RPS = Number(__ENV.STATUS_RPS || 4);
const ROOMS = Number(__ENV.ROOMS || 250);
const FINISH_ROOMS = Number(__ENV.FINISH_ROOMS || 100);
const PROBE_ROOMS = Number(__ENV.PROBE_ROOMS || 10);
const TIME_SCALE = Number(__ENV.TIME_SCALE || 1);
const RECOVERY_EXTRA_MIN = Number(__ENV.RECOVERY_EXTRA_MIN || 0);
// L60 창은 못 보낸 요청이 없어야 한다(무효 규칙) — maxVUs ≥ rps × 10초
const MAXVUS_L60 = Number(__ENV.MAXVUS_L60 || Math.max(50, Math.ceil(L60 * 10)));
// 과부하 창은 상한을 두고 못 보낸 수를 보고만 한다 — 두 비교군에 같은 값
const MAXVUS_OVERLOAD = Number(__ENV.MAXVUS_OVERLOAD || 1500);

const RUNNERS = ROOMS * 4;
const PROBES = PROBE_ROOMS * 4;
const FINISHERS = FINISH_ROOMS * 4;

// 분 단위 일정 → 회차 시작 기준 초
const m = (minutes) => minutes * 60 * TIME_SCALE;
const SEC = {
  connectEnd: m(4),
  runnersOnlyEnd: m(7),
  preSpikeEnd: m(12),
  rampEnd: m(13),
  overloadEnd: m(15),
  recoveryEnd: m(19 + RECOVERY_EXTRA_MIN),
  t0: m(24 + RECOVERY_EXTRA_MIN),
};
// W1 — L60 × 30초 < 400이면 표본을 채우도록 늘린다(PREREG 「판정 방식」)
const W1_SEC = Math.max(30, L60 > 0 ? Math.ceil(400 / L60) : 30) * TIME_SCALE;
SEC.w1End = SEC.t0 + W1_SEC;
SEC.w2End = SEC.t0 + 180 * TIME_SCALE;
SEC.afterEnd = SEC.t0 + m(10);
const TOTAL_SEC = SEC.afterEnd;

if (!JWT_SECRET) {
  throw new Error('JWT_SECRET이 비어 있습니다');
}
if (!(L60 > 0)) {
  throw new Error('L60(rps)을 지정하세요 — SC0 램프로 얼린 값');
}

// 회차 시작 시각 — 모든 VU가 같은 기준으로 창을 자른다. setup의 반환값은 VU에 복사된다.
// 시나리오의 startTime은 setup이 끝난 때부터 세므로 여기서 잰 시각과 몇 ms만 어긋난다
export function setup() {
  const startMs = Date.now();
  console.log(`[회차] run_id=${RUN_ID} start=${new Date(startMs).toISOString()} `
    + `T0=${new Date(startMs + SEC.t0 * 1000).toISOString()} end=${new Date(startMs + TOTAL_SEC * 1000).toISOString()}`);
  return { startMs };
}

function phaseFn(startMs) {
  return (ms) => {
    const s = (ms - startMs) / 1000;
    if (s < 0) return 'before';
    if (s < SEC.connectEnd) return 'connect';
    if (s < SEC.runnersOnlyEnd) return 'runners_only';
    if (s < SEC.preSpikeEnd) return 'pre_spike';
    if (s < SEC.rampEnd) return 'ramp';
    if (s < SEC.overloadEnd) return 'overload';
    if (s < SEC.recoveryEnd) return 'recovery';
    if (s < SEC.t0) return 'pre_burst';
    if (s < SEC.w1End) return 'w1';
    if (s < SEC.w2End) return 'w2';
    if (s < SEC.afterEnd) return 'after';
    return 'end';
  };
}

const dur = (sec) => `${Math.max(1, Math.round(sec))}s`;
const restStart = dur(SEC.runnersOnlyEnd);
const restLength = TOTAL_SEC - SEC.runnersOnlyEnd;

export const options = {
  setupTimeout: '60s',
  scenarios: {
    runners: {
      executor: 'per-vu-iterations',
      exec: 'runner',
      vus: RUNNERS + PROBES,
      iterations: 1,
      maxDuration: dur(TOTAL_SEC + 300),
    },
    rest_mix: {
      executor: 'ramping-arrival-rate',
      exec: 'mix',
      startTime: restStart,
      startRate: L60,
      timeUnit: '1s',
      preAllocatedVUs: MAXVUS_L60,
      maxVUs: MAXVUS_OVERLOAD,
      stages: [
        { target: L60, duration: dur(SEC.preSpikeEnd - SEC.runnersOnlyEnd) },
        { target: L60 * OVERLOAD_MULT, duration: dur(SEC.rampEnd - SEC.preSpikeEnd) },
        { target: L60 * OVERLOAD_MULT, duration: dur(SEC.overloadEnd - SEC.rampEnd) },
        { target: L60, duration: '1s' },
        { target: L60, duration: dur(TOTAL_SEC - SEC.overloadEnd - 1) },
      ],
    },
    rest_status: {
      executor: 'constant-arrival-rate',
      exec: 'status',
      startTime: restStart,
      duration: dur(restLength),
      rate: STATUS_RPS,
      timeUnit: '1s',
      // 앱이 멈췄을 때 VU를 새로 만드느라 못 보내지 않게 상한까지 미리 만든다(무효 규칙)
      preAllocatedVUs: 100,
      maxVUs: 100,
    },
    probe_readiness: {
      executor: 'constant-arrival-rate',
      exec: 'readiness',
      duration: dur(TOTAL_SEC),
      rate: probeHosts().length,
      timeUnit: '1s',
      preAllocatedVUs: 50,
      maxVUs: 50,
    },
    probe_light: {
      executor: 'constant-arrival-rate',
      exec: 'light',
      duration: dur(TOTAL_SEC),
      rate: restHosts().length,
      timeUnit: '1s',
      preAllocatedVUs: 50,
      maxVUs: 50,
    },
  },
  tags: { run_id: String(RUN_ID), scenario_set: 'combined' },
};

// 이 시나리오 안의 반복 번호 = 사용자 번호(VU마다 한 번이라 0부터 빠짐없다).
// exec.vu.idInTest는 쓰지 않는다 — VU 번호는 모든 시나리오가 나눠 가져 러너가 0번부터 받는다는 보장이 없다.
// 방 0–(FINISH_ROOMS−1)은 끝내기, 그다음 방은 상시, 마지막 PROBE_ROOMS개는 탐침
export function runner(data) {
  const userIndex = exec.scenario.iterationInTest;
  const room = Math.floor(userIndex / 4);
  const phaseAt = phaseFn(data.startMs);
  const at = (sec) => data.startMs + sec * 1000;
  // 시작 폭주를 피해 방 단위로 3분에 퍼뜨린다 — 같은 방 넷은 같이 붙는다
  const allRooms = ROOMS + PROBE_ROOMS;
  const startAtMs = at((room / allRooms) * m(3));

  if (userIndex < FINISHERS) {
    // 0–300 ms 안에 퍼진 동시 끝내기 — 러너가 이 시각에 타이머를 건다
    const jitterMs = (userIndex / FINISHERS) * 300;
    runRunner({
      userIndex, runId: RUN_ID, lane: 'finisher', phaseAt, jwtSecret: JWT_SECRET,
      startAtMs, finishAtMs: at(SEC.t0) + jitterMs, t0Ms: at(SEC.t0), endAtMs: null, reconnectAtMs: [],
    });
    return;
  }
  if (userIndex < RUNNERS) {
    runRunner({
      userIndex, runId: RUN_ID, lane: 'steady', phaseAt, jwtSecret: JWT_SECRET,
      startAtMs, finishAtMs: null, endAtMs: at(TOTAL_SEC), reconnectAtMs: [],
    });
    return;
  }
  // 탐침 — 급증 전 창과 과부하 창에 한 번씩, 창 안에 고르게 끊고 다시 붙는다
  const probeOrdinal = userIndex - RUNNERS;
  const frac = (probeOrdinal + 0.5) / PROBES;
  const inPreSpike = SEC.runnersOnlyEnd + 30 * TIME_SCALE
    + frac * (SEC.preSpikeEnd - SEC.runnersOnlyEnd - 60 * TIME_SCALE);
  const inOverload = SEC.rampEnd + 10 * TIME_SCALE
    + frac * (SEC.overloadEnd - SEC.rampEnd - 20 * TIME_SCALE);
  runRunner({
    userIndex, runId: RUN_ID, lane: 'probe', phaseAt, jwtSecret: JWT_SECRET,
    startAtMs, finishAtMs: null, endAtMs: at(TOTAL_SEC), reconnectAtMs: [at(inPreSpike), at(inOverload)],
  });
}

export function mix(data) {
  restMix(phaseFn(data.startMs));
}

export function status(data) {
  restStatus(phaseFn(data.startMs));
}

export function readiness(data) {
  const hosts = probeHosts();
  probeReadiness(hosts[exec.scenario.iterationInTest % hosts.length], phaseFn(data.startMs));
}

export function light(data) {
  const hosts = restHosts();
  probeLight(hosts[exec.scenario.iterationInTest % hosts.length], phaseFn(data.startMs));
}
