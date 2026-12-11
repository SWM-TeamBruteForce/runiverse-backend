// SC0 램프(K-SC0-2) — 앱 한 대에 REST 섞기를 2분마다 STEP_RPS씩 올려 REST_CAP1을 찾는다. L60 = 0.6 × REST_CAP1.
// 시드(seed-v2.sql)가 먼저다. 러너는 붙이지 않는다.
//
//   docker run --rm --network host -v ~/load_test:/scripts:ro -e JWT_SECRET \
//     -e REST_HOSTS=<A′ 한 대 ip:8080> -e RUN_ID=<시드 run_id> grafana/k6:0.54.0 run /scripts/msa/k6/scenarios/sc0-ramp.js
//
// 끝나면 단계마다 p95 · 오류율 · 못 보낸 수와 REST_CAP1을 찍는다. 선택: MAX_RPS(150) · STEP_RPS(10) · STEP_SEC(120)
import exec from 'k6/execution';
import { restMix } from '../lib/rest.js';

const STEP_RPS = Number(__ENV.STEP_RPS || 10);
const STEP_SEC = Number(__ENV.STEP_SEC || 120);
const MAX_RPS = Number(__ENV.MAX_RPS || 150);
const STEPS = Array.from({ length: Math.floor(MAX_RPS / STEP_RPS) }, (_, i) => (i + 1) * STEP_RPS);
const name = (rps) => `step_${String(rps).padStart(4, '0')}`;

const scenarios = {};
// 단계별 하위 지표를 요약에 남기려면 임계값이 있어야 한다 — 늘 참인 값이다
const thresholds = {};
STEPS.forEach((rps, i) => {
  scenarios[name(rps)] = {
    executor: 'constant-arrival-rate', exec: 'step', rate: rps, timeUnit: '1s',
    startTime: `${i * STEP_SEC}s`, duration: `${STEP_SEC}s`,
    preAllocatedVUs: rps * 2, maxVUs: rps * 10, gracefulStop: '0s',
  };
  thresholds[`http_req_duration{phase:${name(rps)}}`] = ['p(95)>=0'];
  thresholds[`http_req_failed{phase:${name(rps)}}`] = ['rate>=0'];
  thresholds[`dropped_iterations{scenario:${name(rps)}}`] = ['count>=0'];
});

export const options = { scenarios, thresholds };

export function step() {
  const phase = exec.scenario.name;
  restMix(() => phase);
}

// PREREG K-SC0-2 — p95가 첫 단계의 2배 초과 / 오류 > 0.5% / 못 보낸 요청 > 0 중 처음 나온 단계에서 멈춘 것으로 본다
export function handleSummary(data) {
  const value = (metric, key) => {
    const found = data.metrics[metric];
    return found && found.values[key] !== undefined ? found.values[key] : 0;
  };
  const lines = ['rps     p95(ms)   오류%   못보냄  판정'];
  let base = null;
  let cap = 0;
  let stopped = false;
  STEPS.forEach((rps) => {
    const p95 = value(`http_req_duration{phase:${name(rps)}}`, 'p(95)');
    const failed = value(`http_req_failed{phase:${name(rps)}}`, 'rate') * 100;
    const dropped = value(`dropped_iterations{scenario:${name(rps)}}`, 'count');
    base = base === null ? p95 : base;
    const bad = p95 > base * 2 || failed > 0.5 || dropped > 0;
    stopped = stopped || bad;
    if (!stopped) {
      cap = rps;
    }
    lines.push(`${String(rps).padEnd(6)}  ${p95.toFixed(1).padStart(8)}  ${failed.toFixed(2).padStart(6)}  `
      + `${String(dropped).padStart(6)}  ${stopped ? '넘음' : '통과'}`);
  });
  lines.push('', `REST_CAP1 = ${cap} rps → L60 = ${Math.floor(cap * 0.6)} rps`, '');
  return { stdout: lines.join('\n') };
}
