package com.runiverse.running_session.infrastructure.redis.running;

import java.util.UUID;

// 탈퇴한 사용자의 연결을 닫으라는 통지(D-89) — 받은 인스턴스가 자기에게 붙은 그 사용자의 연결을 닫는다
public record AccountCloseMessage(UUID userId) {
}
