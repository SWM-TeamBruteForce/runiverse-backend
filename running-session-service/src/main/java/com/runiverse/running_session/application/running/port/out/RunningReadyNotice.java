package com.runiverse.running_session.application.running.port.out;

import java.time.LocalDateTime;

// 연결 하나에 보낼 곧 시작 통지 — 남은 시간은 보내는 인스턴스가 보내는 순간에 잰다
public record RunningReadyNotice(Long runningRoomId, LocalDateTime scheduledStartAt, long startsInMs) {
}
