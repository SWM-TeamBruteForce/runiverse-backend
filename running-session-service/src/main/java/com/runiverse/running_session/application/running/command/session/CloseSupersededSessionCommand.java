package com.runiverse.running_session.application.running.command.session;

import java.time.Instant;
import java.util.UUID;

public record CloseSupersededSessionCommand(UUID userId, String winnerSessionId, Instant winnerRegisteredAt) {
}
