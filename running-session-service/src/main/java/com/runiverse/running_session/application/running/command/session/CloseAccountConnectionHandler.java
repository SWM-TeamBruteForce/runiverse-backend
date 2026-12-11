package com.runiverse.running_session.application.running.command.session;

import com.runiverse.running_session.application.running.port.in.CloseAccountConnectionUsecase;
import com.runiverse.running_session.application.running.port.out.RunningConnection;
import com.runiverse.running_session.application.running.port.out.RunningRoomMembershipPort;
import com.runiverse.running_session.application.running.port.out.RunningSessionPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

// 탈퇴한 사용자의 연결을 이 인스턴스에서 닫는다(D-89). 갈아타기처럼 닫기 전에 연결표 · 명부에서 먼저 뺀다 —
// 닫힌 소켓의 종료 처리가 빠질 것이 없어 상대에게 끊김을 퍼뜨리지 않는다. 결과는 정산이 따로 알린다
@Slf4j
@Component
@RequiredArgsConstructor
public class CloseAccountConnectionHandler implements CloseAccountConnectionUsecase {

    private final RunningSessionPort runningSessionPort;
    private final RunningRoomMembershipPort runningRoomMembershipPort;

    @Override
    public void handle(CloseAccountConnectionCommand command) {
        UserId userId = new UserId(command.userId());
        runningSessionPort.find(userId)
                // 그 사이 소켓이 닫혀 이미 빠졌으면 할 일이 없다
                .filter(connection -> runningSessionPort.remove(userId, connection))
                .ifPresent(connection -> close(userId, connection));
    }

    private void close(UserId userId, RunningConnection connection) {
        runningRoomMembershipPort.leave(userId);
        connection.closeForAccountDeletion();
        log.info("[러닝] 탈퇴 사용자 연결 닫기 완료 - userId={}", userId.value());
    }
}
