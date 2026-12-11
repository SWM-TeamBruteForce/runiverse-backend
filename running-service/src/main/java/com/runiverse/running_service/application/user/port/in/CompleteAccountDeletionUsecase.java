package com.runiverse.running_service.application.user.port.in;

import com.runiverse.running_service.application.user.command.accountdeletion.CompleteAccountDeletionCommand;

// 러닝 세션의 탈퇴 정리 완료(14-6)를 받아 결과를 반영하고, 넘긴 자리가 없으면 계정을 지운다(D-89 · D-93)
public interface CompleteAccountDeletionUsecase {

    void handle(CompleteAccountDeletionCommand command);
}
