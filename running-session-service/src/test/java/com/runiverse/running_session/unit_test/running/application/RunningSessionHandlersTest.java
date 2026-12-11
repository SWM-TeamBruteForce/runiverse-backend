package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.session.CloseAccountConnectionCommand;
import com.runiverse.running_session.application.running.command.session.CloseAccountConnectionHandler;
import com.runiverse.running_session.application.running.command.session.CloseSupersededSessionCommand;
import com.runiverse.running_session.application.running.command.session.CloseSupersededSessionHandler;
import com.runiverse.running_session.application.running.command.session.RegisterRunningSessionCommand;
import com.runiverse.running_session.application.running.command.session.RegisterRunningSessionHandler;
import com.runiverse.running_session.application.running.command.session.RemoveRunningSessionCommand;
import com.runiverse.running_session.application.running.command.session.RemoveRunningSessionHandler;
import com.runiverse.running_session.application.running.common.LiveRunningStatusChanger;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.PublishSupersedePort;
import com.runiverse.running_session.application.running.port.out.RunningRoomMembershipPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.infrastructure.websocket.RunningSessionRegistryAdapter;
import com.runiverse.running_session.support.FakeRunningConnection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

// 연결표는 진짜(인스턴스 메모리)를 쓰고 명부 · 발행만 흉내 낸다 — 표의 값 비교가 판정의 핵심이다
@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 연결 등록 · 제거 · 갈아타기 · 탈퇴 닫기 핸들러 단위 테스트")
class RunningSessionHandlersTest {

    private static final long ROOM_ID = 125L;
    private static final UUID USER = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UserId USER_ID = new UserId(USER);
    private static final Integer TARGET = 5000;
    private static final Instant T0 = Instant.parse("2026-12-08T10:00:00Z");

    @Mock
    private RunningRoomMembershipPort membershipPort;
    @Mock
    private PublishSupersedePort publishSupersedePort;
    @Mock
    private LiveRunningStatusChanger liveRunningStatusChanger;

    private RunningSessionRegistryAdapter registry;
    private RegisterRunningSessionHandler registerHandler;
    private RemoveRunningSessionHandler removeHandler;
    private CloseSupersededSessionHandler closeHandler;
    private CloseAccountConnectionHandler accountCloseHandler;

    @BeforeEach
    void setUp() {
        registry = new RunningSessionRegistryAdapter();
        registerHandler = new RegisterRunningSessionHandler(registry, membershipPort, publishSupersedePort);
        removeHandler = new RemoveRunningSessionHandler(registry, membershipPort, liveRunningStatusChanger);
        closeHandler = new CloseSupersededSessionHandler(registry, membershipPort);
        accountCloseHandler = new CloseAccountConnectionHandler(registry, membershipPort);
    }

    @Nested
    @DisplayName("등록")
    class Register {

        @Test
        @DisplayName("표에 넣고 명부에 올린 뒤 연결 id · 등록 시각을 실어 발행한다")
        void registersJoinsThenPublishes() {
            FakeRunningConnection connection = new FakeRunningConnection("s1", T0);

            registerHandler.handle(new RegisterRunningSessionCommand(USER, ROOM_ID, connection));

            assertThat(registry.find(USER_ID)).containsSame(connection);
            InOrder order = inOrder(membershipPort, publishSupersedePort);
            order.verify(membershipPort).join(USER_ID, ROOM_ID);
            order.verify(publishSupersedePort).publish(USER, ROOM_ID, "s1", T0);
        }

        @Test
        @DisplayName("같은 인스턴스의 옛 연결은 통지를 기다리지 않고 바로 닫는다")
        void closesLocalOldConnection() {
            FakeRunningConnection old = new FakeRunningConnection("s1", T0);
            FakeRunningConnection fresh = new FakeRunningConnection("s2", T0.plusSeconds(5));
            registerHandler.handle(new RegisterRunningSessionCommand(USER, ROOM_ID, old));

            registerHandler.handle(new RegisterRunningSessionCommand(USER, ROOM_ID, fresh));

            assertThat(old.supersededCloses()).isEqualTo(1);
            assertThat(fresh.supersededCloses()).isZero();
            assertThat(registry.find(USER_ID)).containsSame(fresh);
        }

        @Test
        @DisplayName("같은 연결의 RUNNING_START 재전송은 자기를 닫지 않는다")
        void resendDoesNotCloseItself() {
            FakeRunningConnection connection = new FakeRunningConnection("s1", T0);
            registerHandler.handle(new RegisterRunningSessionCommand(USER, ROOM_ID, connection));

            registerHandler.handle(new RegisterRunningSessionCommand(USER, ROOM_ID, connection));

            assertThat(connection.supersededCloses()).isZero();
        }
    }

    @Nested
    @DisplayName("제거")
    class Remove {

        @Test
        @DisplayName("자기 연결이 빠지면 명부에서도 빼고 방에 끊김을 알린다")
        void removesOwnConnectionAndLeaves() {
            FakeRunningConnection connection = new FakeRunningConnection("s1", T0);
            registry.register(USER_ID, connection);

            removeHandler.handle(new RemoveRunningSessionCommand(USER, connection, ROOM_ID, TARGET));

            assertThat(registry.find(USER_ID)).isEmpty();
            verify(membershipPort).leave(USER_ID);
            verify(liveRunningStatusChanger).change(ROOM_ID, USER_ID, TARGET, LiveRunningStatus.DISCONNECTED);
        }

        @Test
        @DisplayName("새 연결이 자리를 가져간 옛 연결의 종료는 명부를 건드리지 않는다")
        void supersededConnectionDoesNotLeave() {
            FakeRunningConnection old = new FakeRunningConnection("s1", T0);
            FakeRunningConnection fresh = new FakeRunningConnection("s2", T0.plusSeconds(5));
            registry.register(USER_ID, old);
            registry.register(USER_ID, fresh);

            removeHandler.handle(new RemoveRunningSessionCommand(USER, old, ROOM_ID, TARGET));

            assertThat(registry.find(USER_ID)).containsSame(fresh);
            verify(membershipPort, never()).leave(any());
            verifyNoInteractions(liveRunningStatusChanger);
        }

        @Test
        @DisplayName("RUNNING_START 전에 끊긴 연결은 뺄 것이 없다")
        void unregisteredConnectionIsIgnored() {
            removeHandler.handle(new RemoveRunningSessionCommand(USER, null, null, null));

            verify(membershipPort, never()).leave(any());
        }
    }

    @Nested
    @DisplayName("갈아타기 통지")
    class CloseSuperseded {

        @Test
        @DisplayName("통지보다 먼저 붙은 다른 연결은 표 · 명부에서 먼저 빼고 닫는다")
        void removesThenClosesOlderConnection() {
            FakeRunningConnection old = new FakeRunningConnection("s1", T0);
            registry.register(USER_ID, old);

            closeHandler.handle(new CloseSupersededSessionCommand(USER, "other", T0.plusSeconds(5)));

            assertThat(old.supersededCloses()).isEqualTo(1);
            assertThat(registry.find(USER_ID)).isEmpty();
            verify(membershipPort).leave(USER_ID);
        }

        @Test
        @DisplayName("먼저 뺐으므로 닫힌 소켓의 종료 처리는 명부를 다시 건드리지 않는다(늦은 끊김 없음)")
        void closedSocketRemovalIsNoop() {
            FakeRunningConnection old = new FakeRunningConnection("s1", T0);
            registry.register(USER_ID, old);
            closeHandler.handle(new CloseSupersededSessionCommand(USER, "other", T0.plusSeconds(5)));

            removeHandler.handle(new RemoveRunningSessionCommand(USER, old, ROOM_ID, TARGET));

            verify(membershipPort).leave(USER_ID);   // 갈아타기 때 한 번뿐이다
            verifyNoInteractions(liveRunningStatusChanger);   // 다시 붙은 사람의 끊김이 늦게 퍼지지 않는다(D-118 2)
        }

        @Test
        @DisplayName("통지보다 늦게 등록된 연결은 닫지 않는다 — 다른 인스턴스에 갔다가 돌아온 경우")
        void keepsConnectionRegisteredAfterWinner() {
            FakeRunningConnection back = new FakeRunningConnection("s3", T0.plusSeconds(10));
            registry.register(USER_ID, back);

            closeHandler.handle(new CloseSupersededSessionCommand(USER, "s2", T0.plusSeconds(5)));

            assertThat(back.supersededCloses()).isZero();
            assertThat(registry.find(USER_ID)).containsSame(back);
            verify(membershipPort, never()).leave(any());
        }

        @Test
        @DisplayName("자기 통지를 되받으면 닫지 않는다")
        void ignoresOwnNotice() {
            FakeRunningConnection winner = new FakeRunningConnection("s1", T0);
            registry.register(USER_ID, winner);

            closeHandler.handle(new CloseSupersededSessionCommand(USER, "s1", T0));

            assertThat(winner.supersededCloses()).isZero();
            verify(membershipPort, never()).leave(any());
        }

        @Test
        @DisplayName("이 인스턴스에 그 사용자의 연결이 없으면 아무것도 하지 않는다")
        void noConnectionHere() {
            closeHandler.handle(new CloseSupersededSessionCommand(USER, "s2", T0));

            verify(membershipPort, never()).leave(any());
        }
    }

    @Nested
    @DisplayName("탈퇴 연결 닫기")
    class CloseAccount {

        @Test
        @DisplayName("그 사용자의 연결을 표 · 명부에서 먼저 빼고 정상 종료로 닫는다")
        void removesThenCloses() {
            FakeRunningConnection connection = new FakeRunningConnection("s1", T0);
            registry.register(USER_ID, connection);

            accountCloseHandler.handle(new CloseAccountConnectionCommand(USER));

            assertThat(connection.accountDeletionCloses()).isEqualTo(1);
            assertThat(connection.supersededCloses()).isZero();
            assertThat(registry.find(USER_ID)).isEmpty();
            verify(membershipPort).leave(USER_ID);
        }

        @Test
        @DisplayName("먼저 뺐으므로 닫힌 소켓의 종료 처리는 상대에게 끊김을 퍼뜨리지 않는다")
        void closedSocketRemovalIsNoop() {
            FakeRunningConnection connection = new FakeRunningConnection("s1", T0);
            registry.register(USER_ID, connection);
            accountCloseHandler.handle(new CloseAccountConnectionCommand(USER));

            removeHandler.handle(new RemoveRunningSessionCommand(USER, connection, ROOM_ID, TARGET));

            verify(membershipPort).leave(USER_ID);
            verifyNoInteractions(liveRunningStatusChanger);
        }

        @Test
        @DisplayName("이 인스턴스에 그 사용자의 연결이 없으면 아무것도 하지 않는다")
        void noConnectionHere() {
            accountCloseHandler.handle(new CloseAccountConnectionCommand(USER));

            verify(membershipPort, never()).leave(any());
        }
    }
}
