package com.runiverse.running_session.application.running.port.out;

// 참가자 결과를 메인에 보낸다 — 끝을 확정하는 트랜잭션 안에서 부른다(아웃박스, 함께 커밋된다)
public interface PublishParticipantResultPort {

    void publish(ParticipantResult result);
}
