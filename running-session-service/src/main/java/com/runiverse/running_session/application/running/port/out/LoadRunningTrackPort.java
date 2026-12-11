package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.common.vo.UserId;

public interface LoadRunningTrackPort {

    RunningTrack load(Long runningRoomId, UserId userId);
}
