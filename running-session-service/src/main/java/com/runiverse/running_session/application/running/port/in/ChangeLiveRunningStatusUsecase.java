package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.status.ChangeLiveRunningStatusCommand;

// 참가자의 화면 상태를 바꾸고 방에 알린다 — 지금은 시작(RUNNING)이 부른다. 일시정지 · 재개는 그 기능과 함께 더한다
public interface ChangeLiveRunningStatusUsecase {

    void handle(ChangeLiveRunningStatusCommand command);
}
