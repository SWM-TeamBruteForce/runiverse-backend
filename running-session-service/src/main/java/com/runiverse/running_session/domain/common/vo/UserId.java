package com.runiverse.running_session.domain.common.vo;

import com.runiverse.running_session.domain.common.exception.InvalidUserIdFormatException;
import com.runiverse.running_session.domain.common.exception.UserIdRequiredException;

import java.util.UUID;

// 메인 사용자 ID — 메인과 같은 규칙(UUIDv7). 세션에 사용자 테이블이 없어 논리 참조다
public record UserId(UUID value) {

    public UserId {
        if (value == null) {
            throw new UserIdRequiredException();
        }
        if (value.version() != 7) {
            throw new InvalidUserIdFormatException();
        }
    }
}
