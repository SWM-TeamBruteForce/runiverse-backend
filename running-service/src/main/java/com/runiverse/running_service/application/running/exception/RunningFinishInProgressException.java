package com.runiverse.running_service.application.running.exception;

import com.runiverse.running_service.application.common.exception.BusinessException;
import com.runiverse.running_service.application.common.exception.RunningErrorCode;

// 다른 연결이 같은 러닝의 끝내기를 처리하는 중이다(끝내기 임대가 있다).
// 코드는 RUNNING_TRACK_UNAVAILABLE을 그대로 쓴다 — 앱은 종료가 이 코드로 거절되면 러닝을 이어 가며
// '종료하지 못했어요. 다시 길게 눌러주세요'로 안내한다(자동으로 다시 보내지 않는다). 사용자가 다시 누르면 그때는 앞 요청이
// 끝나 확정되거나 '이미 끝남' ack를 받는다 — 앱 수정이 없다(D-82). 저장소 장애와 가르는 것은 이 예외 이름과
// runiverse.running.finish.inprogress다
public class RunningFinishInProgressException extends BusinessException {

    public RunningFinishInProgressException() {
        super(RunningErrorCode.RUNNING_TRACK_UNAVAILABLE);
    }
}
