package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.confirmroom.ConfirmRunningRoomCommand;

// 방 확정(14-1)을 받아 러닝 DB에 넣는다
public interface ConfirmRunningRoomUsecase {

    void handle(ConfirmRunningRoomCommand command);
}
