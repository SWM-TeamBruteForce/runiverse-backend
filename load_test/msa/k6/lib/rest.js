// REST 부하 · 프로브 (v2, D-95). 도착률 고정(열린 모델) 시나리오의 반복 하나가 요청 하나다.
// 섞기(PREREG 「실행 규칙」 4): 읽기 db_heavy 6개를 같은 비중으로 고르고, 2-2는 따로 고정 rps로 보낸다.
// 판정은 2-2까지 합친 인증 REST 전체, api_group별 값은 보고만 한다.
//
// 시나리오가 부른다:
//   restMix(phaseAt)     db_heavy 6개 중 하나
//   restStatus(phaseAt)  2-2 상태 조회
//   probeReadiness(host, phaseAt) / probeLight(host, phaseAt)  인스턴스마다 1 rps 프로브(대상은 probeHosts() · restHosts())

import http from 'k6/http';
import { Counter, Trend } from 'k6/metrics';
import { mintAccessToken } from '../../../k6/lib/token.js';
import { recordCardIdOf, resultRoomIdOf, viewerIdOf } from './ids-v2.js';

// 메인 주소 — A′는 두 대, B2는 메인 한 대
const REST_HOSTS = (__ENV.REST_HOSTS || __ENV.APP_HOSTS || 'localhost:8080')
  .split(',').map((h) => h.trim()).filter(Boolean);
// 프로브 대상 — 앱(WS) · 메인 주소 전부. B2의 세션 인스턴스도 프로브한다
const PROBE_HOSTS = [...new Set([
  ...(__ENV.APP_HOSTS || 'localhost:8080').split(','),
  ...REST_HOSTS,
].map((h) => h.trim()).filter(Boolean))];
const BASE_PATH = '/api/v1';
const RUN_ID = Number(__ENV.RUN_ID || 1);
const VIEWERS = Number(__ENV.VIEWERS || 200);
const JWT_SECRET = __ENV.JWT_SECRET;
// 7-1 기간 — 시드한 기록 날짜를 품어야 한다(최대 31일)
const RECORDS_FROM = __ENV.RECORDS_FROM || '2026-11-01';
const RECORDS_TO = __ENV.RECORDS_TO || '2026-11-30';
// 10-9 검색어 — 시드한 닉네임 앞부분
const SEARCH_Q = __ENV.SEARCH_Q || 'lt';
// 기록 카드 시드가 너무 오래 걸리면 8-1을 뺀다(두 비교군 같게)
const SKIP_CARD = __ENV.SKIP_CARD === 'true';
const APP_HEADERS = {
  'X-App-Platform': __ENV.APP_PLATFORM || 'ANDROID',
  'X-App-Version': __ENV.APP_VERSION || '1.2.0',
};
// 클라이언트 시간 제한은 서버 풀 대기(5초)와 같은 값으로 두지 않는다(규칙 8)
const TIMEOUT = '10s';

const restErrors = new Counter('v2_rest_errors');
const probeFailed = new Counter('v2_probe_failed');
const probeLatency = new Trend('v2_probe_ms', true);

// 토큰 서명은 VU마다 한 번 — 보기 사용자별로 들고 있는다
const tokens = {};
function tokenOf(ordinal) {
  if (!tokens[ordinal]) {
    tokens[ordinal] = mintAccessToken(JWT_SECRET, viewerIdOf(ordinal));
  }
  return tokens[ordinal];
}

function pick(list) {
  return list[Math.floor(Math.random() * list.length)];
}

// 반복마다 보기 사용자와 인스턴스를 고른다 — ALB 없이 k6가 고르게 나눈다
function call(apiGroup, path, ordinal, phaseAt) {
  const host = pick(REST_HOSTS);
  const sentAt = Date.now();
  const tags = { api_group: apiGroup, phase: phaseAt(sentAt), host, name: apiGroup };
  const res = http.get(`http://${host}${BASE_PATH}${path}`, {
    headers: { Authorization: `Bearer ${tokenOf(ordinal)}`, ...APP_HEADERS },
    timeout: TIMEOUT,
    tags,
  });
  if (res.status !== 200) {
    restErrors.add(1, { ...tags, status: String(res.status) });
  }
  return res;
}

const MIX = [
  ['records_list', (o) => `/users/me/running-records?from=${RECORDS_FROM}&to=${RECORDS_TO}`],
  ['results', (o) => `/running-rooms/${resultRoomIdOf(RUN_ID, o)}/results`],
  ['split_results', (o) => `/running-rooms/${resultRoomIdOf(RUN_ID, o)}/split-results`],
  ['friend_recommendations', () => '/users/me/friend-recommendations'],
  ['user_search', () => `/users/search?q=${encodeURIComponent(SEARCH_Q)}`],
  ['record_card', (o) => `/record-cards/${recordCardIdOf(RUN_ID, o)}`],
].filter(([group]) => !(SKIP_CARD && group === 'record_card'));

export function restMix(phaseAt) {
  const ordinal = Math.floor(Math.random() * VIEWERS);
  const [group, path] = pick(MIX);
  call(group, path(ordinal), ordinal, phaseAt);
}

export function restStatus(phaseAt) {
  const ordinal = Math.floor(Math.random() * VIEWERS);
  call('user_status', '/users/me/status', ordinal, phaseAt);
}

// readiness — 인증 없이, 필터도 타지 않는 경로다. 시간 제한 5초(PREREG)
export function probeReadiness(host, phaseAt) {
  const sentAt = Date.now();
  const tags = { probe: 'readiness', phase: phaseAt(sentAt), host };
  const res = http.get(`http://${host}${BASE_PATH}/actuator/health/readiness`, { timeout: '5s', tags });
  probeLatency.add(Date.now() - sentAt, tags);
  if (res.status !== 200) {
    probeFailed.add(1, { ...tags, status: String(res.status) });
  }
}

// 인증 가벼운 GET — 버전 확인 필터와 인증을 지나는 가장 싼 요청(2-2)
export function probeLight(host, phaseAt) {
  const sentAt = Date.now();
  const tags = { probe: 'light', phase: phaseAt(sentAt), host };
  const res = http.get(`http://${host}${BASE_PATH}/users/me/status`, {
    headers: { Authorization: `Bearer ${tokenOf(0)}`, ...APP_HEADERS },
    timeout: '5s',
    tags,
  });
  probeLatency.add(Date.now() - sentAt, tags);
  if (res.status !== 200) {
    probeFailed.add(1, { ...tags, status: String(res.status) });
  }
}

export function probeHosts() {
  return PROBE_HOSTS;
}

// probeLight 대상 — 2-2는 메인 API라 B2의 세션 주소에는 보내지 않는다
export function restHosts() {
  return REST_HOSTS;
}
