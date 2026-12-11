package com.runiverse.running_session.application.running.command.session;

import com.runiverse.running_session.application.running.port.in.CloseSupersededSessionUsecase;
import com.runiverse.running_session.application.running.port.out.RunningConnection;
import com.runiverse.running_session.application.running.port.out.RunningRoomMembershipPort;
import com.runiverse.running_session.application.running.port.out.RunningSessionPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

// 메인과 두 가지가 다르다(D-118 2 · 3).
// 1) 닫기 전에 연결표 · 명부에서 먼저 뺀다 — 닫힌 소켓의 종료 처리가 빠질 것이 없어 늦은 끊김을 퍼뜨리지 않는다.
// 2) 통지보다 늦게 등록된 연결은 닫지 않는다 — 다른 인스턴스로 갔다가 곧 돌아온 연결을 늦게 온 통지가 닫지 않게 한다
@Component
@RequiredArgsConstructor
public class CloseSupersededSessionHandler implements CloseSupersededSessionUsecase {

    private final RunningSessionPort runningSessionPort;
    private final RunningRoomMembershipPort runningRoomMembershipPort;

    @Override
    public void handle(CloseSupersededSessionCommand command) {
        UserId userId = new UserId(command.userId());
        runningSessionPort.find(userId)
                .filter(connection -> !connection.id().equals(command.winnerSessionId()))
                .filter(connection -> connection.registeredAt().isBefore(command.winnerRegisteredAt()))
                // 그 사이 소켓이 닫혀 이미 빠졌으면 할 일이 없다
                .filter(connection -> runningSessionPort.remove(userId, connection))
                .ifPresent(connection -> close(userId, connection));
    }

    private void close(UserId userId, RunningConnection connection) {
        runningRoomMembershipPort.leave(userId);
        connection.closeSuperseded();
    }
}
