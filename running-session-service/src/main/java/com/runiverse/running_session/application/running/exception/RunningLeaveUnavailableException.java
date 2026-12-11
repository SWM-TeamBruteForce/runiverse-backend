package com.runiverse.running_session.application.running.exception;

import com.runiverse.running_session.application.common.exception.BusinessException;
import com.runiverse.running_session.application.common.exception.RunningErrorCode;

// 이미 뛰기 시작한 사람은 나가기로 끝내지 않는다 — 트랙 · 기록이 저장되지 않는다. 끝내기(forced=true)로 그만둔다
public class RunningLeaveUnavailableException extends BusinessException {

    public RunningLeaveUnavailableException() {
        super(RunningErrorCode.RUNNING_LEAVE_UNAVAILABLE);
    }
}
