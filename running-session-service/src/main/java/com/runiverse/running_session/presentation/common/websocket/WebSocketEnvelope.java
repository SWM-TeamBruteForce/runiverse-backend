package com.runiverse.running_session.presentation.common.websocket;

// 메인과 같은 봉투다 — event는 메시지 타입, data는 본문
public record WebSocketEnvelope(String event, Object data) {
}
