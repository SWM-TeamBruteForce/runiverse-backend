package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.session.RegisterRunningSessionCommand;

// RUNNING_START가 통과한 연결을 이 인스턴스에 등록하고 다른 인스턴스의 옛 연결을 닫게 알린다
public interface RegisterRunningSessionUsecase {

    void handle(RegisterRunningSessionCommand command);
}
