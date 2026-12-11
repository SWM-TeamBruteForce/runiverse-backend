package com.runiverse.running_session.application.running.exception;

import com.runiverse.running_session.application.common.exception.BusinessException;
import com.runiverse.running_session.application.common.exception.RunningErrorCode;

// 닫힌 방에서는 나갈 것이 없다 — 시작 · 대기 거절과 같은 코드로 답한다
public class RunningNotLeavableException extends BusinessException {

    public RunningNotLeavableException() {
        super(RunningErrorCode.INVALID_ROOM_STATE);
    }
}
