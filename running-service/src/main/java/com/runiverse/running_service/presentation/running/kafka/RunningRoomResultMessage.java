package com.runiverse.running_service.presentation.running.kafka;

// 러닝 결과 토픽({env}.running-room.result)의 본문 — 같은 토픽 · 같은 방 키로 이벤트 둘이 와서 event_type으로 가른다.
// schema_version · event_type은 RunningRoomResultMessageMapper가 본문을 읽을 때 먼저 보고 둘 중 하나로 옮긴다
public sealed interface RunningRoomResultMessage permits ParticipantResultMessage, RoomCombosMessage {
}
