package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.progress.BroadcastRunningProgressCommand;

// 방 채널로 받은 진행을 이 인스턴스에 붙은 참가자에게 보낸다
public interface BroadcastRunningProgressUsecase {

    void handle(BroadcastRunningProgressCommand command);
}
