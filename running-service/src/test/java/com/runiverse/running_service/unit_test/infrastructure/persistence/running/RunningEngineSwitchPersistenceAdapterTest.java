package com.runiverse.running_service.unit_test.infrastructure.persistence.running;

import com.runiverse.running_service.domain.running.engine.vo.RunningEngine;
import com.runiverse.running_service.infrastructure.persistence.running.RunningEngineSwitchJpaEntity;
import com.runiverse.running_service.infrastructure.persistence.running.RunningEngineSwitchPersistenceAdapter;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
@DisplayName("엔진 스위치 어댑터 단위 테스트")
class RunningEngineSwitchPersistenceAdapterTest {

    @Mock
    private EntityManager entityManager;

    @Test
    @DisplayName("설정 행이 없으면 옛 엔진이다 — 행 넣기를 빠뜨려도 방 확정이 새지 않는다")
    void legacyWhenRowMissing() {
        // given
        given(entityManager.find(RunningEngineSwitchJpaEntity.class, RunningEngineSwitchJpaEntity.SINGLE_ROW_ID))
                .willReturn(null);

        // when & then
        assertThat(new RunningEngineSwitchPersistenceAdapter(entityManager).load()).isEqualTo(RunningEngine.LEGACY);
    }

    @Test
    @DisplayName("설정 행이 있으면 그 값을 쓴다")
    void readsRow() throws Exception {
        // given — 앱은 이 행을 만들지 않는다(운영 SQL이 넣는다). 테스트에서만 리플렉션으로 채운다
        given(entityManager.find(RunningEngineSwitchJpaEntity.class, RunningEngineSwitchJpaEntity.SINGLE_ROW_ID))
                .willReturn(row(RunningEngine.SESSION));

        // when & then
        assertThat(new RunningEngineSwitchPersistenceAdapter(entityManager).load()).isEqualTo(RunningEngine.SESSION);
    }

    private static RunningEngineSwitchJpaEntity row(RunningEngine engine) throws Exception {
        Constructor<RunningEngineSwitchJpaEntity> constructor =
                RunningEngineSwitchJpaEntity.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        RunningEngineSwitchJpaEntity entity = constructor.newInstance();
        Field field = RunningEngineSwitchJpaEntity.class.getDeclaredField("engine");
        field.setAccessible(true);
        field.set(entity, engine);
        return entity;
    }
}
