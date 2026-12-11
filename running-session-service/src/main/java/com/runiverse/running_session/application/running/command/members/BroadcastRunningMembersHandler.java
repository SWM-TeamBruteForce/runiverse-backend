package com.runiverse.running_session.application.running.command.members;

import com.runiverse.running_session.application.running.common.RunningWaitingAssembler;
import com.runiverse.running_session.application.running.port.in.BroadcastRunningMembersUsecase;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomMembersPort;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.RunningSessionPort;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.Set;

// 대기 멤버 변화(RUNNING_MEMBERS_UPDATED, D-123) — 방 채널을 받은 인스턴스가 자기 연결에만 보낸다.
// 목록은 받는 순간 방을 다시 읽어 만든다 — 이탈이 겹쳐도 마지막에 읽은 쪽이 남은 사람 전부를 싣는다.
// 그 방에 붙은 연결이 하나도 없으면 읽지 않는다
@Service
@RequiredArgsConstructor
public class BroadcastRunningMembersHandler implements BroadcastRunningMembersUsecase {

    private final LoadRunningRoomMembersPort loadRunningRoomMembersPort;
    private final LoadRunningRoomPort loadRunningRoomPort;
    private final RunningWaitingAssembler runningWaitingAssembler;
    private final RunningSessionPort runningSessionPort;

    @Override
    @Transactional(readOnly = true)
    public void handle(BroadcastRunningMembersCommand command) {
        Set<UserId> members = loadRunningRoomMembersPort.usersIn(command.runningRoomId());
        if (members.isEmpty()) {
            return;
        }
        Optional<RunningRoom> room = loadRunningRoomPort.loadById(new RunningRoomId(command.runningRoomId()));
        // 그새 닫힌 방은 대기 화면이 없다
        if (room.isEmpty() || room.get().getStatus().isTerminal()) {
            return;
        }
        GetRunningWaitingResult waiting = runningWaitingAssembler.assemble(room.get());
        members.forEach(member -> runningSessionPort.find(member)
                .ifPresent(connection -> connection.sendMembers(waiting)));
    }
}
