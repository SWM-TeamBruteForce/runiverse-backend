package com.runiverse.running_service.application.user.exception;

import com.runiverse.running_service.application.common.exception.BusinessException;
import com.runiverse.running_service.application.common.exception.UserErrorCode;

// 세션의 탈퇴 정리 완료(14-6)를 쓸 수 없다 — saga가 없거나 그 사용자의 탈퇴가 아니다.
// 다시 받아도 같아서 Kafka 오류 처리기가 보관 표에 남기고 넘긴다. 문구는 보관 표의 error 칸에 남아 사람이 원인을 본다
public class AccountCleanupNotApplicableException extends BusinessException {

    public AccountCleanupNotApplicableException(String reason) {
        super(UserErrorCode.ACCOUNT_CLEANUP_NOT_APPLICABLE, reason);
    }
}
