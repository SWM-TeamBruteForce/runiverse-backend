package com.runiverse.running_session.domain.running.combo.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningComboErrorCode;

public class ComboUsersNotOrderedException extends BusinessException {

    public ComboUsersNotOrderedException() {
        super(RunningComboErrorCode.COMBO_USERS_NOT_ORDERED);
    }
}
