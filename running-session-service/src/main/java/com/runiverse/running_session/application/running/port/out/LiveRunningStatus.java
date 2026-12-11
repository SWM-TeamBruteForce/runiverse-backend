package com.runiverse.running_session.application.running.port.out;

// 러닝 화면에 그리는 참가자 상태 — 메인과 같은 4값 · 같은 바꾸기 규칙이다(RUNNING_STARTED · RUNNING_PROGRESS_UPDATED의 status)
public enum LiveRunningStatus {
    RUNNING,
    PAUSED,
    DISCONNECTED,
    FINISHED;

    // previous가 null이면 아직 상태가 없는 참가자다
    public boolean canChangeFrom(LiveRunningStatus previous) {
        // 끝난 뒤 닫히는 연결이 FINISHED를 덮으면 안 된다
        if (previous == FINISHED) {
            return false;
        }
        // 끊김은 붙어 있던 참가자에게만 일어난다 — 한 번도 붙지 않은 참가자는 상태가 없는 그대로 둔다
        if (this == DISCONNECTED) {
            return previous == RUNNING || previous == PAUSED;
        }
        // 좌표 · PAUSE · RESUME · 시작이 왔다는 것 자체가 연결돼 있다는 뜻이다 — DISCONNECTED에서도 넘어간다
        return true;
    }
}
