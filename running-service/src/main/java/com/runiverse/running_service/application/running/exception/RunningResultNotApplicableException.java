package com.runiverse.running_service.application.running.exception;

import com.runiverse.running_service.application.common.exception.BusinessException;
import com.runiverse.running_service.application.common.exception.RunningErrorCode;

// 세션이 보낸 참가자 결과 · 방 콤보를 메인 사본에 쓸 수 없다 — 참가 행이 없거나, 번호의 주인이 다르거나, 내용이 계약에 어긋난다.
// 다시 받아도 같아서 Kafka 오류 처리기가 보관 표에 남기고 넘긴다. 문구는 보관 표의 error 칸에 남아 사람이 원인을 본다
public class RunningResultNotApplicableException extends BusinessException {

    public RunningResultNotApplicableException(String reason) {
        super(RunningErrorCode.RUNNING_RESULT_NOT_APPLICABLE, reason);
    }
}
