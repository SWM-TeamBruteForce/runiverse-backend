package com.runiverse.running_session.application.running.query.waiting;

import com.runiverse.running_session.application.running.common.RunningWaitingAssembler;
import com.runiverse.running_session.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_session.application.running.exception.RunningNotWaitableException;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.port.in.GetRunningWaitingUsecase;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 확정 뒤 대기 입장(D-119) — 아무것도 바꾸지 않아 방 행을 잠그지 않고 읽는다.
// 시작 시각이 지난 방도 받는다 — 앱이 이어서 RUNNING_START를 보낸다
@Component
@RequiredArgsConstructor
public class GetRunningWaitingHandler implements GetRunningWaitingUsecase {

    private final LoadRunningRoomPort loadRunningRoomPort;
    private final RunningWaitingAssembler runningWaitingAssembler;

    @Override
    @Transactional(readOnly = true)
    public GetRunningWaitingResult handle(GetRunningWaitingQuery query) {
        // 확정이 아직 닿지 않은 방이면 아무것도 기억하지 않고 거절한다 — 앱이 잠시 뒤 다시 보낸다(D-98)
        RunningRoom room = loadRunningRoomPort.loadById(new RunningRoomId(query.runningRoomId()))
                .orElseThrow(RunningSessionUnavailableException::new);
        // 나간 사람은 참가가 끝나(deleted_at) 대기 화면에 돌아오지 못한다
        room.activePlayerOf(new UserId(query.userId())).orElseThrow(NotRoomPlayerException::new);
        if (room.getStatus().isTerminal()) {
            throw new RunningNotWaitableException();
        }
        return runningWaitingAssembler.assemble(room);
    }
}
