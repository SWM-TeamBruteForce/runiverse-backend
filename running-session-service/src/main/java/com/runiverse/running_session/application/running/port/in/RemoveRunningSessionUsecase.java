package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.session.RemoveRunningSessionCommand;

// 소켓이 닫힌 연결을 연결표 · 명부에서 뺀다 — 방 나가기가 아니다
public interface RemoveRunningSessionUsecase {

    void handle(RemoveRunningSessionCommand command);
}
