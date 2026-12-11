package com.runiverse.running_session.application.running.command.status;

import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;

import java.util.UUID;

// targetDistanceMeters는 목표 없는 솔로 방이면 null이다
public record ChangeLiveRunningStatusCommand(UUID userId, Long runningRoomId, Integer targetDistanceMeters,
                                             LiveRunningStatus status) {
}
