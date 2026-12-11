package com.runiverse.running_session.presentation.running.websocket.message;

import com.runiverse.running_session.application.running.port.out.RunningProgress;

// RUNNING_PROGRESS_UPDATED — 메인과 같은 모양이다(api-spec 5)
public record RunningProgressPayload(
        String userId,
        int distanceMeters,
        Integer targetDistanceMeters,
        Integer currentPaceSecondsPerKm,
        // RUNNING | PAUSED | DISCONNECTED | FINISHED
        String status
) {

    public static RunningProgressPayload from(RunningProgress progress) {
        return new RunningProgressPayload(
                progress.userId().toString(),
                progress.distanceMeters(),
                progress.targetDistanceMeters(),
                progress.currentPaceSecondsPerKm(),
                progress.status().name());
    }
}
