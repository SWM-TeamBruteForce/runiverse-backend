package com.runiverse.running_session.application.running.command.start;

// targetDistanceMeters는 목표 없는 솔로면 null이다
public record StartRunningResult(Long runningRoomId, Integer targetDistanceMeters) {
}
