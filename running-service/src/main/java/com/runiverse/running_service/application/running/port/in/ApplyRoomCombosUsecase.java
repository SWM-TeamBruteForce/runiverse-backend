package com.runiverse.running_service.application.running.port.in;

import com.runiverse.running_service.application.running.command.roomcombo.ApplyRoomCombosCommand;

// 세션이 방을 닫으며 보낸 방 콤보(api-spec 14-4)를 메인 사본에 넣는다 — 결과 토픽 리스너가 부른다
public interface ApplyRoomCombosUsecase {

    void handle(ApplyRoomCombosCommand command);
}
