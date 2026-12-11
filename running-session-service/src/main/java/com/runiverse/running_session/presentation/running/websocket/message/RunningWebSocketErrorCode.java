package com.runiverse.running_session.presentation.running.websocket.message;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// 봉투 단계 실패 — 유스케이스에 닿기 전이라 WS 전용 코드다. 코드 · 문구는 메인과 같다(api-spec 5)
@Getter
@RequiredArgsConstructor
public enum RunningWebSocketErrorCode {
    MALFORMED_MESSAGE("MALFORMED_MESSAGE", "메시지 형식이 올바르지 않습니다."),
    MISSING_MESSAGE_TYPE("MISSING_MESSAGE_TYPE", "메시지 타입이 없습니다."),
    UNSUPPORTED_MESSAGE_TYPE("UNSUPPORTED_MESSAGE_TYPE", "지원하지 않는 메시지 타입입니다."),
    INVALID_REQUEST("INVALID_REQUEST", "요청 형식이 올바르지 않습니다."),
    // RUNNING_START 없이 러닝 중 메시지를 보냈다 — 대기 입장만 한 연결도 여기 걸린다(D-119 3)
    RUNNING_NOT_STARTED("RUNNING_NOT_STARTED", "러닝이 시작되지 않았습니다."),
    // 마지막 그물 — 계약에 없는 예외가 새면 내부 사정을 흘리지 않고 이 고정 문구로 답한다
    INTERNAL_SERVER_ERROR("INTERNAL_SERVER_ERROR", "서버 오류가 발생했습니다.");

    private final String code;
    private final String message;
}
