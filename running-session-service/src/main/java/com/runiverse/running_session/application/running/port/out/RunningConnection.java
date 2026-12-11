package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;

import java.time.Instant;
import java.util.List;

// 이 인스턴스에 붙은 러닝 연결 하나
public interface RunningConnection {

    // 같은 사용자의 다른 연결과 구분하는 식별자
    String id();

    // RUNNING_START로 등록된 시각 — 다른 인스턴스의 갈아타기 통지가 늦게 와도
    // 그 뒤에 붙은 연결은 닫지 않게 견준다(D-118 3)
    Instant registeredAt();

    // 마지막 연결이 이긴다 — 밀려난 쪽을 닫는다. 앱은 이 종료 코드면 다시 붙지 않는다
    void closeSuperseded();

    // 계정이 탈퇴했다 — 정상 종료로 닫는다(메인과 같다). 다시 붙어도 남은 참가가 없어 할 일이 없다
    void closeForAccountDeletion();

    // 진행 정보를 밀어 넣는다. 실패해도 던지지 않는다 —
    // 한 명에게 못 보냈다고 나머지 참가자의 브로드캐스트가 멈추면 안 된다
    void sendProgress(RunningProgress progress);

    // 콤보를 밀어 넣는다. 받는 사람이 낀 관계 전부를 담으며,
    // 빈 목록은 아무와도 겹치지 않았다는 뜻이다. 실패해도 던지지 않는다
    void sendCombo(List<RunningComboPeer> peers);

    // 곧 시작 통지를 밀어 넣는다(D-122). 실패해도 던지지 않는다 — 앱은 시작 시각에 스스로 시작한다
    void sendReady(RunningReadyNotice notice);

    // 대기 멤버 변화(RUNNING_MEMBERS_UPDATED) — 누가 확정 뒤에 나갔다(D-123)
    void sendMembers(GetRunningWaitingResult members);
}
