package com.runiverse.running_service.application.user.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;

// 탈퇴 처리 중(DELETING)인가 — 끝나지 않은 탈퇴 saga가 있으면 그렇다. users에 상태 칸을 두지 않는다
public interface CheckAccountDeletingPort {

    boolean isDeleting(UserId userId);
}
