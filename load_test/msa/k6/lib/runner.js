// 러너 하나 = 소켓 하나 (v2, D-95). VU 하나가 러너 하나다.
// 옛 하네스(load_test/k6/running.js)의 token · ids · track을 고치지 않고 불러 쓴다.
// 다른 점:
//   - 앱 IP 여럿에 VU 번호로 나눠 붙는다 — 같은 방 러너가 두 인스턴스에 갈라진다(ALB 없음)
//   - 자리 역할(서 있기 · 일시정지 · 의도한 재연결)이 없다 — 모두 그냥 달린다
//   - 배치 RTT를 거리로 짝짓는다 — 본인 진행 알림의 distanceMeters에 맞는 배치와 짝짓고, 그보다 앞선 배치는 '빠짐'이다
//   - 끝내기 첫 전송은 finishAtMs에 건 타이머로 보낸다 — 1초 틱에 묶으면 0–300 ms가 0–1.3초로 퍼진다
//   - 끝내기를 앱처럼 다시 보내고, 성공을 세 정의로 센다(PREREG 「실행 규칙」 8, `K-SC9-4`).
//     보내지 못한 끝내기 러너도 원인을 붙여 실패로 센다 — 분모는 끝내기 러너 전원이다
//   - 정해진 시각에 끊고 다시 붙는 탐침을 지원한다(`K-SC10-2`)
//
// 시나리오가 runRunner(cfg)를 부른다. cfg:
//   userIndex     시드 사용자 번호(ids.js 규칙)
//   runId         시드 run_id
//   lane          steady | finisher | probe — 지표 태그
//   phaseAt(ms)   그 시각의 창 이름을 돌려준다 — 지표 태그(판정 창으로 자르는 데 쓴다)
//   startAtMs     연결을 여는 시각
//   finishAtMs    RUNNING_FINISH를 보낼 시각, null이면 끝내지 않고 endAtMs에 닫는다
//   endAtMs       끝내지 않는 러너가 연결을 닫는 시각
//   reconnectAtMs 끊고 다시 붙을 시각 목록(탐침), 없으면 []
//   jwtSecret     토큰 서명 비밀값

import ws from 'k6/ws';
import { check, sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import { mintAccessToken } from '../../../k6/lib/token.js';
import { roomIdOf, userIdOf } from '../../../k6/lib/ids.js';
import { createTrack, nextPoint } from '../../../k6/lib/track.js';

// 앱 주소 — 쉼표로 여럿. B2는 세션 주소만 준다
const APP_HOSTS = (__ENV.APP_HOSTS || 'localhost:8080').split(',').map((h) => h.trim()).filter(Boolean);
const WS_PATH = __ENV.WS_PATH || '/api/v1/ws/running';
// 시드한 app_versions 행의 최소 버전 이상이어야 한다 — 낮으면 403, 행이 없으면 500
const APP_VERSION_HEADERS = {
  'X-App-Platform': __ENV.APP_PLATFORM || 'ANDROID',
  'X-App-Version': __ENV.APP_VERSION || '1.2.0',
};

const BATCH_SECONDS = 10;
// track.js의 RUN_SPEED와 같은 값
const RUN_SPEED = 3.0;
// 서버는 하버사인(지구 반경 6,371,008.8 m)으로 누적하고 트랙은 위도 1도 = 111,320 m로 만든다.
// 북쪽 직선이라 서버 거리 = 트랙 거리 × 이 비율이다 — 안 고치면 4 km에서 4.5 m 어긋난다
const SERVER_DISTANCE_SCALE = (Math.PI * 6371008.8 / 180) / 111320;
// 짝 허용 오차 — 배치 사이 거리(약 30 m)의 절반. 서버 값은 반올림 정수(±0.5 m)이고 걸러 내는 좌표가 없다
const MATCH_TOLERANCE_M = (RUN_SPEED * BATCH_SECONDS) / 2;
// 짝이 이 시간 안에 오지 않으면 그 배치는 '빠짐'이다 — 10초를 넘는 느린 응답도 RTT로 잰다
const MISS_AFTER_MS = Number(__ENV.MISS_AFTER_MS || 30000);
// 끝내기 다시 보내기: 첫 전송 뒤 15초 기다리고, 그 뒤 2 · 4 · 8 · 16초 간격. 60초까지 성공으로 센다
const FINISH_FIRST_WAIT_MS = 15000;
const FINISH_BACKOFF_MS = [2000, 4000, 8000, 16000];
const FINISH_GIVE_UP_MS = 60000;
// 끝내기에 대한 ERROR 중 이 코드면 15초를 기다리지 않고 다음 간격에 다시 보낸다
const FINISH_RETRY_CODES = ['INTERNAL_SERVER_ERROR', 'RUNNING_TRACK_UNAVAILABLE'];
// RUNNING_STARTED를 이 시간 안에 못 받으면 닫고 다시 붙는다 — 응답 없는 연결이 VU를 붙잡지 않게
const START_TIMEOUT_MS = 30000;
// B2: 방 확정이 세션에 아직 닿지 않았으면(D-98) 닫지 않고 같은 소켓으로 다시 시작한다 — START_TIMEOUT_MS까지
const START_UNAVAILABLE_CODE = 'RUNNING_SESSION_UNAVAILABLE';
const START_RETRY_MS = 2000;
// 서버가 끊었을 때 앱처럼 다시 붙는 간격과 최대 횟수(탐침의 의도한 끊김은 세지 않는다)
const RECONNECT_GAP_SECONDS = 3;
const MAX_UNEXPECTED_RECONNECTS = 5;

const handshakeStatus = new Counter('v2_handshake_status');
const startRtt = new Trend('v2_start_rtt', true);
const startFailed = new Counter('v2_start_failed');
const startTimeout = new Counter('v2_start_timeout');
const batchRtt = new Trend('v2_batch_rtt', true);
const batchSent = new Counter('v2_batch_sent');
const batchMissed = new Counter('v2_batch_missed');
const wsErrors = new Counter('v2_ws_errors');
const unexpectedClose = new Counter('v2_unexpected_close');
const earlyFinish = new Counter('v2_early_finish');
const finishAckMs = new Trend('v2_finish_ack_ms', true);
const finishWithin10s = new Rate('v2_finish_within_10s');
const finishRun14 = new Rate('v2_finish_run14');
const finishWithin60s = new Rate('v2_finish_within_60s');
const finishAttempts = new Counter('v2_finish_attempts');
// 첫 전송 시각 — 0–300 ms 퍼짐을 원시 CSV에서 확인한다(값은 T0 기준 ms)
const finishFirstSent = new Trend('v2_finish_first_sent_ms');
const finishFailCause = new Counter('v2_finish_fail');
// ack를 받은 끝내기 러너 — user 태그는 여기에만 단다(끝내기 러너 수만큼). 무결성 출력과 맞춰 I1(ack_without_record)을 낸다
const finishAcked = new Counter('v2_finish_acked');

export function hostFor(userIndex) {
  return APP_HOSTS[userIndex % APP_HOSTS.length];
}

function send(socket, event, data) {
  socket.send(JSON.stringify({ event, data }));
}

function tags(runner, now) {
  return { lane: runner.lane, phase: runner.phaseAt(now), host: runner.host };
}

// 보낸 배치를 줄에 넣는다 — 진행 알림에 sequence가 없어 배치 뒤 누적 거리로 짝짓는다
function flush(socket, runner) {
  if (runner.buffer.length === 0) {
    return;
  }
  const now = Date.now();
  send(socket, 'RUNNING_LOCATION_UPDATE', { locations: runner.buffer });
  runner.lastBatch = runner.buffer;
  runner.buffer = [];
  runner.pending.push({ sentAt: now, expectedM: runner.track.distance * SERVER_DISTANCE_SCALE });
  batchSent.add(1, tags(runner, now));
}

// 오래 짝이 없는 배치를 '빠짐'으로 거둔다
function expireMissing(runner, now) {
  while (runner.pending.length > 0 && now - runner.pending[0].sentAt > MISS_AFTER_MS) {
    const batch = runner.pending.shift();
    batchMissed.add(1, tags(runner, batch.sentAt));
  }
}

// 본인 진행 알림을 거리가 가장 가까운 배치와 짝짓는다. 그보다 앞선 배치는 알림을 잃은 것이라 '빠짐'이다 —
// 순서로 짝지으면 알림 하나를 잃을 때 뒤의 짝이 모두 한 배치씩 밀려 RTT가 10초씩 부푼다.
// 허용 오차 밖이면 배치와 무관한 알림이다(시작 · 재연결 상태 변경, 재전송분만 온 배치) — 버린다
function matchProgress(runner, distanceMeters, now) {
  let best = -1;
  let bestGap = Infinity;
  runner.pending.forEach((batch, i) => {
    const gap = Math.abs(batch.expectedM - distanceMeters);
    if (gap < bestGap) {
      best = i;
      bestGap = gap;
    }
  });
  if (best < 0 || bestGap > MATCH_TOLERANCE_M) {
    return;
  }
  runner.pending.slice(0, best).forEach((batch) => batchMissed.add(1, tags(runner, batch.sentAt)));
  const matched = runner.pending[best];
  batchRtt.add(now - matched.sentAt, tags(runner, matched.sentAt));
  runner.pending = runner.pending.slice(best + 1);
}

// 다시 보내기 타이머 — k6 소켓 타이머는 취소가 없어 세대 번호로 앞선 타이머를 무른다
function scheduleRetry(socket, runner, connection, delayMs) {
  const f = runner.finish;
  f.nextAt = Date.now() + delayMs;
  f.timerGen += 1;
  const gen = f.timerGen;
  socket.setTimeout(() => {
    if (gen !== f.timerGen || !connection.open || f.ackAt !== null || runner.done) {
      return;
    }
    if (Date.now() - f.firstSentAt >= FINISH_GIVE_UP_MS) {
      return;
    }
    sendFinish(socket, runner, connection, Date.now());
  }, delayMs);
}

// 첫 전송부터 60초가 지나면 실패로 적고 닫는다
function scheduleGiveUp(socket, runner, connection) {
  const f = runner.finish;
  socket.setTimeout(() => {
    if (!connection.open || f.ackAt !== null || runner.done) {
      return;
    }
    recordFinish(runner, false, f.lastError || 'TIMEOUT');
    runner.done = true;
    socket.close();
  }, Math.max(0, f.firstSentAt + FINISH_GIVE_UP_MS - Date.now()));
}

function sendFinish(socket, runner, connection, now) {
  flush(socket, runner);
  const f = runner.finish;
  const first = f.firstSentAt === null;
  if (first) {
    f.firstSentAt = now;
    finishFirstSent.add(now - runner.t0Ms, tags(runner, now));
  }
  f.attempts += 1;
  finishAttempts.add(1, tags(runner, f.firstSentAt));
  send(socket, 'RUNNING_FINISH', { forced: true });
  const step = f.attempts === 1
    ? FINISH_FIRST_WAIT_MS
    : FINISH_BACKOFF_MS[Math.min(f.attempts - 2, FINISH_BACKOFF_MS.length - 1)];
  scheduleRetry(socket, runner, connection, step);
  if (first) {
    scheduleGiveUp(socket, runner, connection);
  }
}

// 연결이 시작되면 끝내기 일정을 이 소켓에 건다 — 소켓 타이머는 소켓과 함께 사라진다.
// 아직 안 보냈으면 finishAtMs에 첫 전송(지났으면 바로), 보냈으면 남은 다시 보내기 · 포기 일정
function armFinish(socket, runner, connection) {
  const f = runner.finish;
  if (runner.finishAtMs === null || runner.done || f.ackAt !== null) {
    return;
  }
  const now = Date.now();
  if (f.firstSentAt === null) {
    socket.setTimeout(() => {
      if (connection.open && f.firstSentAt === null && !runner.done) {
        sendFinish(socket, runner, connection, Date.now());
      }
    }, Math.max(0, runner.finishAtMs - now));
    return;
  }
  scheduleRetry(socket, runner, connection, Math.max(0, f.nextAt - now));
  scheduleGiveUp(socket, runner, connection);
}

// 끝내기 결과를 한 번만 기록한다 — 세 정의를 같은 표본에서 낸다. 끝내기 러너만 부른다
function recordFinish(runner, ok, cause) {
  const f = runner.finish;
  if (f.recorded) {
    return;
  }
  f.recorded = true;
  const t = tags(runner, f.firstSentAt === null ? runner.finishAtMs : f.firstSentAt);
  const elapsed = ok ? f.ackAt - f.firstSentAt : null;
  // 경계는 틱이 아니라 시각으로 가른다
  finishWithin10s.add(ok && elapsed <= 10000, t);
  finishWithin60s.add(ok && elapsed <= FINISH_GIVE_UP_MS, t);
  // run 14 정의: 한 번만 보내고, ERROR 없이, 30초 안에 ack. 15초에 다시 보내므로 15초 넘어 온 ack는 attempts ≥ 2라 여기서 빠진다
  finishRun14.add(ok && f.attempts === 1 && f.lastError === null && elapsed <= 30000, t);
  if (ok) {
    finishAckMs.add(elapsed, t);
    finishAcked.add(1, { ...t, user: runner.userId });
  } else {
    finishFailCause.add(1, { ...t, cause });
  }
}

// 끝내기 러너인데 결과가 없으면 원인을 붙여 실패로 센다 — 보내지도 못한 러너를 분모에서 놓치지 않게
function settleFinish(runner) {
  const f = runner.finish;
  if (runner.finishAtMs === null || f.recorded) {
    return;
  }
  let cause;
  if (!runner.everStarted) {
    cause = 'START_FAILED';
  } else if (f.firstSentAt === null) {
    cause = 'NOT_SENT_DISCONNECTED';
  } else {
    cause = f.lastError || 'DISCONNECTED';
  }
  recordFinish(runner, false, cause);
}

// 더 붙지 않을 시각 — 끝내기 러너는 첫 전송(못 보냈으면 예정 시각)부터 60초, 나머지는 endAtMs.
// 재연결 횟수와 무관하게 이 시각을 넘기면 루프를 끝내 VU가 maxDuration까지 남지 않는다
function pastDeadline(runner, now) {
  if (runner.finishAtMs === null) {
    return now >= runner.endAtMs;
  }
  const f = runner.finish;
  const from = f.firstSentAt === null ? runner.finishAtMs : f.firstSentAt;
  return now - from >= FINISH_GIVE_UP_MS;
}

function tick(socket, runner, connection) {
  const now = Date.now();
  expireMissing(runner, now);
  // 끝 시각은 시작 여부와 무관하게 본다
  if (runner.finishAtMs === null && now >= runner.endAtMs) {
    if (connection.started) {
      flush(socket, runner);
    }
    runner.done = true;
    socket.close();
    return;
  }
  // 끝내기를 보낸 뒤에는 좌표를 만들지 않는다 — 다시 보내기 · 포기는 타이머가 맡는다
  if (!connection.started || runner.finish.firstSentAt !== null) {
    return;
  }
  if (runner.reconnectAtMs.length > 0 && now >= runner.reconnectAtMs[0]) {
    runner.reconnectAtMs.shift();
    flush(socket, runner);
    runner.intentionalClose = true;
    socket.close();
    return;
  }
  runner.buffer.push(nextPoint(runner.track, now, false));
}

function onMessage(socket, runner, connection, raw) {
  const message = JSON.parse(raw);
  const now = Date.now();
  switch (message.event) {
    case 'RUNNING_STARTED':
      if (!connection.started) {
        startRtt.add(now - connection.startSentAt, tags(runner, connection.startSentAt));
        connection.started = true;
        runner.everStarted = true;
        // 다시 붙은 직후 마지막 배치를 다시 보낸다 — 서버가 sequence로 거른다.
        // 줄에 넣지 않는다: 그 알림은 이미 반영한 거리를 실어 와 짝 허용 오차 밖이라 버려진다
        if (connection.resend && runner.lastBatch.length > 0) {
          send(socket, 'RUNNING_LOCATION_UPDATE', { locations: runner.lastBatch });
        }
        armFinish(socket, runner, connection);
      }
      break;
    case 'RUNNING_PROGRESS_UPDATED':
      if (message.data.userId === runner.userId && message.data.status === 'RUNNING') {
        matchProgress(runner, message.data.distanceMeters, now);
      }
      break;
    case 'RUNNING_FINISHED':
      if (runner.finish.firstSentAt === null) {
        // 목표 42,195 m라 끝내기 전에 오면 시드가 틀렸다 — 스모크에서 0이어야 한다
        earlyFinish.add(1, tags(runner, now));
        if (runner.finishAtMs !== null) {
          recordFinish(runner, false, 'EARLY_FINISH');
        }
        runner.done = true;
      } else if (runner.finish.ackAt === null) {
        runner.finish.ackAt = now;
        recordFinish(runner, true, null);
        runner.done = true;
      }
      // 바로 끊으면 방 브로드캐스트가 닫힌 소켓에 부딪혀 서버에 전송 WARN이 쌓인다
      socket.setTimeout(() => socket.close(), 1000);
      break;
    case 'ERROR': {
      const code = message.data.code;
      const source = message.data.sourceType || '';
      wsErrors.add(1, { ...tags(runner, now), code, source });
      if (!connection.started) {
        startFailed.add(1, { ...tags(runner, connection.startSentAt), code });
        if (code === START_UNAVAILABLE_CODE) {
          socket.setTimeout(() => {
            if (connection.open && !connection.started) {
              send(socket, 'RUNNING_START', { runningRoomId: runner.roomId });
            }
          }, START_RETRY_MS);
          break;
        }
        // 시작이 거절되면 보낼 것이 없다 — 닫고 바깥 루프가 다시 붙는다
        socket.close();
        break;
      }
      // 끝내기에 대한 ERROR만 본다 — 같은 때 온 배치 ERROR로 다시 보내기를 앞당기지 않는다
      const f = runner.finish;
      if (source === 'RUNNING_FINISH' && f.firstSentAt !== null && f.ackAt === null) {
        f.lastError = code;
        if (FINISH_RETRY_CODES.includes(code) && f.nextAt > now + FINISH_BACKOFF_MS[0]) {
          scheduleRetry(socket, runner, connection, FINISH_BACKOFF_MS[0]);
        }
      }
      break;
    }
    default:
      break;
  }
}

function connect(runner, resend) {
  const connection = { started: false, startSentAt: null, resend, open: false };
  // 끊긴 사이의 짝은 오지 않는다 — 서버 쪽 끊김이면 남은 줄을 '빠짐'으로 거둔다.
  // 탐침이 일부러 끊었으면 세지 않고 버린다 — 끊기 직전에 보낸 배치는 짝이 올 틈이 없어 매번 하나씩 빠짐이 된다
  if (!runner.intentionalClose) {
    runner.pending.forEach((batch) => batchMissed.add(1, tags(runner, batch.sentAt)));
  }
  runner.pending = [];
  runner.intentionalClose = false;
  const url = `ws://${runner.host}${WS_PATH}`;
  const params = { headers: { Authorization: `Bearer ${runner.token}`, ...APP_VERSION_HEADERS } };

  const connectAt = Date.now();
  const response = ws.connect(url, params, (socket) => {
    socket.on('open', () => {
      connection.open = true;
      connection.startSentAt = Date.now();
      // 성공한 핸드셰이크는 연 순간의 창에 센다 — ws.connect는 소켓이 닫힐 때 돌아온다
      handshakeStatus.add(1, { ...tags(runner, connection.startSentAt), code: '101' });
      send(socket, 'RUNNING_START', { runningRoomId: runner.roomId });
      socket.setTimeout(() => {
        if (connection.open && !connection.started) {
          startTimeout.add(1, tags(runner, connection.startSentAt));
          socket.close();
        }
      }, START_TIMEOUT_MS);
      socket.setInterval(() => tick(socket, runner, connection), 1000);
      socket.setInterval(() => {
        if (connection.started && runner.finish.firstSentAt === null) {
          flush(socket, runner);
        }
      }, BATCH_SECONDS * 1000);
    });
    socket.on('message', (raw) => onMessage(socket, runner, connection, raw));
    socket.on('close', () => {
      connection.open = false;
    });
    socket.on('error', (e) => {
      wsErrors.add(1, { ...tags(runner, Date.now()), code: 'SOCKET_ERROR', source: '' });
      console.error(`[${runner.userId}] 소켓 오류 - ${e.error()}`);
    });
  });

  // 실패한 핸드셰이크는 바로 돌아온다 — 연결을 시도한 시각의 창에 센다
  const status = response ? response.status : 0;
  if (status !== 101) {
    handshakeStatus.add(1, { ...tags(runner, connectAt), code: String(status) });
  }
  check(response, { 'WS 핸드셰이크 101': (r) => r && r.status === 101 });
}

export function runRunner(cfg) {
  const userId = userIdOf(cfg.userIndex);
  const runner = {
    userId,
    host: hostFor(cfg.userIndex),
    roomId: roomIdOf(cfg.runId, cfg.userIndex),
    lane: cfg.lane,
    phaseAt: cfg.phaseAt,
    token: mintAccessToken(cfg.jwtSecret, userId),
    track: createTrack(Math.floor(cfg.userIndex / 4), cfg.userIndex % 4),
    finishAtMs: cfg.finishAtMs,
    t0Ms: cfg.t0Ms,
    endAtMs: cfg.endAtMs,
    reconnectAtMs: [...(cfg.reconnectAtMs || [])],
    buffer: [],
    lastBatch: [],
    // 짝을 기다리는 배치 {sentAt, expectedM} — 보낸 순서(거리 오름차순)
    pending: [],
    intentionalClose: false,
    everStarted: false,
    done: false,
    finish: {
      firstSentAt: null, nextAt: null, ackAt: null, attempts: 0,
      lastError: null, recorded: false, timerGen: 0,
    },
  };

  const waitMs = cfg.startAtMs - Date.now();
  if (waitMs > 0) {
    sleep(waitMs / 1000);
  }

  let unexpected = 0;
  connect(runner, false);
  while (!runner.done) {
    if (pastDeadline(runner, Date.now())) {
      break;
    }
    if (runner.intentionalClose) {
      // 탐침의 의도한 끊김 — 앱처럼 바로 다시 붙는다
      connect(runner, true);
      continue;
    }
    unexpectedClose.add(1, tags(runner, Date.now()));
    unexpected += 1;
    if (unexpected > MAX_UNEXPECTED_RECONNECTS) {
      console.error(`[${userId}] 재연결 ${MAX_UNEXPECTED_RECONNECTS}회 초과 — 포기합니다`);
      break;
    }
    sleep(RECONNECT_GAP_SECONDS);
    connect(runner, true);
  }
  settleFinish(runner);
}
