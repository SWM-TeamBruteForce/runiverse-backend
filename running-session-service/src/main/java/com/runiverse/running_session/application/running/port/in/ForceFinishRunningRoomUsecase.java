package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishRunningRoomCommand;

import java.time.LocalDateTime;
import java.util.Optional;

public interface ForceFinishRunningRoomUsecase {

    // 뛰던 사람이 남았으면 다시 깨울 시각을 돌려준다 — 다 끝났으면 비어 있다(D-83)
    Optional<LocalDateTime> handle(ForceFinishRunningRoomCommand command);
}
