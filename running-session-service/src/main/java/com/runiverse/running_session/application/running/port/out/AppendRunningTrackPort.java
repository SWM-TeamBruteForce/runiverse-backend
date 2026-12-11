package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.common.vo.UserId;

import java.util.List;

public interface AppendRunningTrackPort {

    int append(Long runningRoomId, UserId userId, List<TrackPoint> points);
}
