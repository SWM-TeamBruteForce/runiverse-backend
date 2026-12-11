package com.runiverse.running_session.domain.running.player.vo;

// 참가가 어떻게 끝났나 — 세션에만 있다(erd 7장). 끝날 때 세션이 적고, 참가자 결과(14-3)를 다시 만들 때 쓴다.
// 메인은 이 값을 두지 않고 이벤트로만 받는다
public enum RunningPlayerEndReason {
    COMPLETED, // 끝까지 달려 끝냄
    GOAL_REACHED, // 목표 거리 도달
    EARLY_FINISH, // 조기 종료
    FORCE_FINISHED, // 강제 종료 시각에 달리는 중이었음
    NO_SHOW, // 강제 종료 시각까지 시작하지 않음
    LEFT_AFTER_CONFIRM, // 확정 뒤 이탈
    ACCOUNT_DELETION // 탈퇴 정산
}
