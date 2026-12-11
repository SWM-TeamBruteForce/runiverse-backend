package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.changeprofile.ChangePlayerProfileCommand;

// 사용자 변경(14-2)을 받아 진행 중 참가의 프로필 사본을 고친다
public interface ChangePlayerProfileUsecase {

    void handle(ChangePlayerProfileCommand command);
}
