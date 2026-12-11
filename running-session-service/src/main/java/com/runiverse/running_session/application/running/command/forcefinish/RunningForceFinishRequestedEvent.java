package com.runiverse.running_session.application.running.command.forcefinish;

// 마지막 러너의 끝내기가 방을 닫았는데 한 번도 시작하지 않은 참가가 남았다 — 커밋 뒤 바로 정리한다
public record RunningForceFinishRequestedEvent(Long runningRoomId) {
}
