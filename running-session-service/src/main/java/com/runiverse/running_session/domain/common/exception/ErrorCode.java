package com.runiverse.running_session.domain.common.exception;

// 도메인 오류 코드 — 메인과 같은 모양이다. 도메인마다 enum 하나씩, 생기는 대로 permits에 더한다
public sealed interface ErrorCode permits RunningRoomErrorCode, RunningPlayerErrorCode, UserErrorCode,
        RunningMetricErrorCode, RunningRecordErrorCode, RunningComboErrorCode, ScheduledJobErrorCode {

    String getCode();

    String getMessage();
}
