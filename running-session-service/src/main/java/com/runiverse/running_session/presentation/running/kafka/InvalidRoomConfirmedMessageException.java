package com.runiverse.running_session.presentation.running.kafka;

// 방 확정이 계약(14-1)을 어겼다 — 다시 받아도 같으니 Kafka 오류 처리기가 보관 표에 남기고 넘긴다.
// 메시지에는 까닭만 싣는다(본문은 보관 표 payload에 남는다 — 닉네임이 로그로 새지 않게)
public class InvalidRoomConfirmedMessageException extends RuntimeException {

    public InvalidRoomConfirmedMessageException(String reason) {
        super(reason);
    }

    public InvalidRoomConfirmedMessageException(String reason, Throwable cause) {
        super(reason, cause);
    }
}
