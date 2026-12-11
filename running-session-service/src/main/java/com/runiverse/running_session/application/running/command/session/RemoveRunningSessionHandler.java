package com.runiverse.running_session.application.running.command.session;

import com.runiverse.running_session.application.running.common.LiveRunningStatusChanger;
import com.runiverse.running_session.application.running.port.in.RemoveRunningSessionUsecase;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.RunningRoomMembershipPort;
import com.runiverse.running_session.application.running.port.out.RunningSessionPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RemoveRunningSessionHandler implements RemoveRunningSessionUsecase {

    private final RunningSessionPort runningSessionPort;
    private final RunningRoomMembershipPort runningRoomMembershipPort;
    private final LiveRunningStatusChanger liveRunningStatusChanger;

    @Override
    public void handle(RemoveRunningSessionCommand command) {
        if (command.connection() == null) {
            return;
        }
        UserId userId = new UserId(command.userId());
        // 실제로 내 연결이 빠졌을 때만 명부에서 빼고 끊김을 알린다 — 새 연결이 가져간 자리 · 갈아타기가 먼저 뺀 자리는
        // 건드리지 않는다. 그래서 다시 붙은 사람의 옛 연결이 늦게 닫혀도 끊김이 퍼지지 않는다(D-118 2)
        if (runningSessionPort.remove(userId, command.connection())) {
            runningRoomMembershipPort.leave(userId);
            // 등록과 함께 방을 새기므로 보통 있다 — 없으면 알릴 방이 없다
            if (command.runningRoomId() == null) {
                return;
            }
            liveRunningStatusChanger.change(command.runningRoomId(), userId,
                    command.targetDistanceMeters(), LiveRunningStatus.DISCONNECTED);
        }
    }
}
