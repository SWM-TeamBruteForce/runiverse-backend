package com.runiverse.running_service.application.user.command.accountdeletion;

import com.runiverse.running_service.application.auth.port.out.BlockAccessTokenPort;
import com.runiverse.running_service.application.auth.port.out.DeleteRefreshTokenPort;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.user.exception.UserNotFoundException;
import com.runiverse.running_service.application.user.port.in.DeleteAccountUsecase;
import com.runiverse.running_service.application.user.port.out.LoadAccountSnapshotPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class DeleteAccountHandler implements DeleteAccountUsecase {

    private final LockUserPort lockUserPort;
    private final LoadAccountSnapshotPort loadAccountSnapshotPort;
    private final DeleteRefreshTokenPort deleteRefreshTokenPort;
    private final BlockAccessTokenPort blockAccessTokenPort;
    private final AccountDeletionRequester accountDeletionRequester;

    @Override
    public void handle(DeleteAccountCommand command) {
        UserId userId = new UserId(command.userId());
        // 0. 같은 유저의 기기 등록과 줄 세운다 — 탈퇴 중에 기기 행이 새로 생기지 않게 한다
        lockUserPort.lock(userId);
        // 1. 없는 계정이면 접수하지 않는다
        loadAccountSnapshotPort.loadAccountSnapshot(userId)
                .orElseThrow(UserNotFoundException::new);
        // 2. 접수만 한다(D-125) — 세션이 맡은 러닝을 정리한 뒤(14-6) 지운다. 응답은 같은 204이고, 토큰은 지금 막는다
        accountDeletionRequester.request(userId);
        revokeTokens(userId, command.accessTokenId());
    }

    // 로그아웃과 같은 두 단계 — refresh를 지우고 지금 access를 막는다
    private void revokeTokens(UserId userId, String accessTokenId) {
        deleteRefreshTokenPort.delete(userId);
        blockAccessTokenPort.block(accessTokenId);
    }
}
