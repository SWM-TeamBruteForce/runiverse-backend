package com.runiverse.running_service.presentation.user.kafka;

// 탈퇴 정리 완료(14-6)가 계약에 어긋난다 — 다시 받아도 같아 Kafka 오류 처리기가 보관하고 넘긴다
public class InvalidAccountCleanupCompletedMessageException extends RuntimeException {

    public InvalidAccountCleanupCompletedMessageException(String reason) {
        super(reason);
    }

    public InvalidAccountCleanupCompletedMessageException(String reason, Throwable cause) {
        super(reason, cause);
    }
}
