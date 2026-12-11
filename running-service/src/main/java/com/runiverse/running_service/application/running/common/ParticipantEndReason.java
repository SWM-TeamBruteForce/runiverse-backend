package com.runiverse.running_service.application.running.common;

// 세션이 참가자 하나의 러닝을 끝낸 까닭(api-spec 14-3 end_reason). 탈퇴 정산(ACCOUNT_DELETION)은 정리 완료(14-6)에만 실린다
public enum ParticipantEndReason {
    COMPLETED,
    GOAL_REACHED,
    EARLY_FINISH,
    FORCE_FINISHED,
    NO_SHOW,
    LEFT_AFTER_CONFIRM,
    ACCOUNT_DELETION;

    // 방을 떠난 끝 — 초대 LEFT · 대기방 채팅 '나갔다' 줄을 남긴다(architecture 「메인 사본과 반영」 8)
    public boolean leavesRoom() {
        return this == LEFT_AFTER_CONFIRM || this == ACCOUNT_DELETION;
    }
}
