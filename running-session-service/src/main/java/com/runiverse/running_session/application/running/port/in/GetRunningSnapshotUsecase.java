package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotQuery;
import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotResult;

// RUNNING_STARTED에 싣는 진입 · 다시 붙기 화면 복구용 스냅샷
public interface GetRunningSnapshotUsecase {

    GetRunningSnapshotResult handle(GetRunningSnapshotQuery query);
}
