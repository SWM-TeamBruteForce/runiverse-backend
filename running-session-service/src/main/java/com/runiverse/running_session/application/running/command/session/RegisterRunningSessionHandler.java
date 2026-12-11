package com.runiverse.running_session.application.running.command.session;

import com.runiverse.running_session.application.running.port.in.RegisterRunningSessionUsecase;
import com.runiverse.running_session.application.running.port.out.PublishSupersedePort;
import com.runiverse.running_session.application.running.port.out.RunningConnection;
import com.runiverse.running_session.application.running.port.out.RunningRoomMembershipPort;
import com.runiverse.running_session.application.running.port.out.RunningSessionPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

// 메인과 같은 순서다 — 등록 → 이 인스턴스의 옛 연결 닫기 → 명부 → 발행
@Component
@RequiredArgsConstructor
public class RegisterRunningSessionHandler implements RegisterRunningSessionUsecase {

    private final RunningSessionPort runningSessionPort;
    private final RunningRoomMembershipPort runningRoomMembershipPort;
    private final PublishSupersedePort publishSupersedePort;

    @Override
    public void handle(RegisterRunningSessionCommand command) {
        RunningConnection connection = command.connection();
        UserId userId = new UserId(command.userId());
        // 이 인스턴스에 남아 있던 옛 연결은 통지를 기다리지 않고 바로 닫는다 — Redis가 죽어 있어도 지켜진다.
        // 표는 이미 새 연결이라 옛 연결의 종료 처리는 아무것도 빼지 않는다
        runningSessionPort.register(userId, connection)
                .ifPresent(RunningConnection::closeSuperseded);
        // 발행보다 먼저 구독해야 자기 통지를 되받아도 승자 판정이 돈다
        runningRoomMembershipPort.join(userId, command.runningRoomId());
        // 다른 인스턴스가 들고 있을지 모를 옛 연결까지 닫게 알린다
        publishSupersedePort.publish(command.userId(), command.runningRoomId(),
                connection.id(), connection.registeredAt());
    }
}
