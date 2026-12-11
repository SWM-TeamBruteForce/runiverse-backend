package com.runiverse.running_session.application.running.exception;

import com.runiverse.running_session.application.common.exception.BusinessException;
import com.runiverse.running_session.application.common.exception.RunningErrorCode;

// 끝난 방에는 대기할 것이 없다 — 시작 거절과 같은 코드로 답한다
public class RunningNotWaitableException extends BusinessException {

    public RunningNotWaitableException() {
        super(RunningErrorCode.INVALID_ROOM_STATE);
    }
}
