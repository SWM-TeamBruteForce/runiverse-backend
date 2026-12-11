package com.runiverse.running_session.presentation.running.websocket.message;

// forced는 필수다 — 비우면 INVALID_REQUEST(api-spec 5-D). 메인과 같다
public record RunningFinishRequest(Boolean forced) {

    public boolean isValid() {
        return forced != null;
    }
}
