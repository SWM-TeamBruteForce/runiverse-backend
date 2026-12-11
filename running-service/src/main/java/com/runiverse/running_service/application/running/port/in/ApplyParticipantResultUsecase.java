package com.runiverse.running_service.application.running.port.in;

import com.runiverse.running_service.application.running.command.result.ApplyParticipantResultCommand;

// 세션이 보낸 참가자 결과(api-spec 14-3)를 메인 사본에 반영한다 — 결과 토픽 리스너가 부른다
public interface ApplyParticipantResultUsecase {

    void handle(ApplyParticipantResultCommand command);
}
