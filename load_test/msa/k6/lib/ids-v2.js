// v2 식별자 규칙 — sql/seed-v2.sql과 반드시 같아야 한다.
// 러너는 옛 규칙(load_test/k6/lib/ids.js)을 그대로 쓰고, 보기 사용자(REST)는 겹치지 않는 번호대를 쓴다
// (PREREG 「실행 규칙」 14 — 러너 사용자와 보기 사용자는 겹치지 않는다).

import { userIdOf } from '../../../k6/lib/ids.js';

// 보기 사용자 번호대 — 러너(0부터 방 × 4)와 겹치지 않게 멀리 둔다
export const VIEWER_BASE_INDEX = 500000;
// 보기 사용자 넷이 끝난 방 하나를 같이 뛴 것으로 시드한다 — 6-1 · 6-2는 참가자만 본다
export const VIEWERS_PER_RESULT_ROOM = 4;
const RESULT_ROOM_BASE = 800000000;

export function viewerIdOf(ordinal) {
  return userIdOf(VIEWER_BASE_INDEX + ordinal);
}

export function resultRoomIdOf(runId, ordinal) {
  return RESULT_ROOM_BASE + runId * 10000 + Math.floor(ordinal / VIEWERS_PER_RESULT_ROOM);
}

// 보기 사용자마다 자기 기록 카드 하나 — 8-1은 UUIDv7 모양만 검사한다(셋째 묶음 첫 글자 7, 넷째 첫 글자 8)
export function recordCardIdOf(runId, ordinal) {
  const run = String(runId).padStart(4, '0');
  return `01900000-${run}-7000-8000-${String(ordinal).padStart(12, '0')}`;
}
