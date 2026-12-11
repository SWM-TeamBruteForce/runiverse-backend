package com.runiverse.running_service.unit_test.running.application;

import com.runiverse.running_service.application.running.command.reconcile.CountReconcileWindowHandler;
import com.runiverse.running_service.application.running.command.reconcile.ReconcileCounts;
import com.runiverse.running_service.application.running.command.reconcile.ReconcileProperties;
import com.runiverse.running_service.application.running.port.out.CountReconcileWindowPort;
import com.runiverse.running_service.application.running.port.out.RecordReconcileMetricPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("대조 창 세기 단위 테스트")
class CountReconcileWindowHandlerTest {

    private static final Duration WINDOW = Duration.ofHours(6);
    private static final Duration GRACE = Duration.ofMinutes(5);

    @Mock
    private CountReconcileWindowPort countReconcileWindowPort;

    @Mock
    private RecordReconcileMetricPort recordReconcileMetricPort;

    private CountReconcileWindowHandler handler;

    @BeforeEach
    void setUp() {
        handler = new CountReconcileWindowHandler(countReconcileWindowPort, recordReconcileMetricPort,
                new ReconcileProperties(WINDOW, GRACE));
    }

    @Test
    @DisplayName("지금 − 창부터 지금 − 유예까지를 세어 그 수를 지표에 넣는다")
    void countsWindowAndRecords() {
        // given
        ReconcileCounts counts = new ReconcileCounts(3, 4, 120, 2);
        given(countReconcileWindowPort.count(any(), any())).willReturn(counts);
        LocalDateTime before = LocalDateTime.now();

        // when
        handler.count();

        // then -> 메인 · 세션이 같은 규칙으로 창을 잡아야 견줄 수 있다
        LocalDateTime after = LocalDateTime.now();
        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> to = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(countReconcileWindowPort).count(from.capture(), to.capture());
        assertThat(from.getValue()).isBetween(before.minus(WINDOW), after.minus(WINDOW));
        assertThat(to.getValue()).isBetween(before.minus(GRACE), after.minus(GRACE));
        assertThat(Duration.between(from.getValue(), to.getValue())).isEqualTo(WINDOW.minus(GRACE));
        verify(recordReconcileMetricPort).windowCounts(counts);
    }
}
