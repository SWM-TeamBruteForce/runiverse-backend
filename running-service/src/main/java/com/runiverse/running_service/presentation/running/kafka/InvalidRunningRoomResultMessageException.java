package com.runiverse.running_service.presentation.running.kafka;

// 러닝 결과 메시지가 계약(14-3 · 14-4)을 어겼다 — 다시 받아도 같으니 Kafka 오류 처리기가 보관 표에 남기고 넘긴다.
// 메시지에는 까닭만 싣는다(본문은 보관 표 payload에 남는다)
public class InvalidRunningRoomResultMessageException extends RuntimeException {

    public InvalidRunningRoomResultMessageException(String reason) {
        super(reason);
    }

    public InvalidRunningRoomResultMessageException(String reason, Throwable cause) {
        super(reason, cause);
    }
}
