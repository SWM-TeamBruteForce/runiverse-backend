package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingQuery;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;

// RUNNING_WAITING에 싣는 확정 뒤 대기 화면의 참가자 목록(D-119)
public interface GetRunningWaitingUsecase {

    GetRunningWaitingResult handle(GetRunningWaitingQuery query);
}
