package com.runiverse.running_session.application.running.command.accountcleanup;

import java.util.UUID;

// 탈퇴 정리 요청(14-5) — topic · eventId · payload는 inbox 기록용이다
public record CleanUpAccountCommand(String topic, String eventId, UUID sagaId, UUID userId, String payload) {
}
