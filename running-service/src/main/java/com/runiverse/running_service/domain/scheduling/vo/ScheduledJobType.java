package com.runiverse.running_service.domain.scheduling.vo;

// 예약된 그 시각에 무엇을 할 것인가
public enum ScheduledJobType {
    MATCH_CLOSE,
    // 시작 전 푸시 — 앱을 닫아 둔 참가자에게도 곧 시작함을 알린다. 받는 사람은 발화 때 방에 남은 참가자다
    RUNNING_REMINDER
}
