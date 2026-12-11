package com.runiverse.running_session.application.running.query.waiting;

import java.util.UUID;

public record GetRunningWaitingQuery(UUID userId, Long runningRoomId) {
}
