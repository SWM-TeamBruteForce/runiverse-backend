package com.runiverse.running_session.application.running.command.changeprofile;

import java.util.UUID;

// 사용자 변경(14-2) — deleted면 nickname · profileImageKey는 없다. topic · eventId · payload는 inbox 기록용이다
public record ChangePlayerProfileCommand(
        String topic,
        String eventId,
        UUID userId,
        boolean deleted,
        String nickname,
        String profileImageKey,
        String payload
) {
}
