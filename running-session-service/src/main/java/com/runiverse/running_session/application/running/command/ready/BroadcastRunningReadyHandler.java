package com.runiverse.running_session.application.running.command.ready;

import com.runiverse.running_session.application.running.port.in.BroadcastRunningReadyUsecase;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomMembersPort;
import com.runiverse.running_session.application.running.port.out.RunningReadyNotice;
import com.runiverse.running_session.application.running.port.out.RunningSessionPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;

// 이 인스턴스에 붙은 그 방 연결에만 보낸다 — 대기 입장(RUNNING_WAIT)도 같은 명부에 든다(D-119).
// 남은 시간은 예약 시각이 아니라 보내는 지금 기준이다 — 발화 · 전달이 밀린 만큼 줄고, 지났으면 0이라 앱이 바로 시작한다
@Service
@RequiredArgsConstructor
public class BroadcastRunningReadyHandler implements BroadcastRunningReadyUsecase {

    private final LoadRunningRoomMembersPort loadRunningRoomMembersPort;
    private final RunningSessionPort runningSessionPort;

    @Override
    public void handle(BroadcastRunningReadyCommand command) {
        long startsInMs = Math.max(0,
                Duration.between(LocalDateTime.now(), command.scheduledStartAt()).toMillis());
        RunningReadyNotice notice =
                new RunningReadyNotice(command.runningRoomId(), command.scheduledStartAt(), startsInMs);
        loadRunningRoomMembersPort.usersIn(command.runningRoomId())
                .forEach(member -> runningSessionPort.find(member)
                        .ifPresent(connection -> connection.sendReady(notice)));
    }
}
