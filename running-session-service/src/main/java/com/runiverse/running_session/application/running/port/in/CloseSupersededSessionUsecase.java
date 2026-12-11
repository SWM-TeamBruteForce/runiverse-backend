package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.session.CloseSupersededSessionCommand;

// 다른 인스턴스의 갈아타기 통지(SUPERSEDE)를 받아 이 인스턴스의 옛 연결을 닫는다
public interface CloseSupersededSessionUsecase {

    void handle(CloseSupersededSessionCommand command);
}
