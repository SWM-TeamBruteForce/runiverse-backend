package com.runiverse.running_session.unit_test.infrastructure.persistence.common;

import com.runiverse.running_session.infrastructure.persistence.common.ClearPersistenceContextAdapter;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.inOrder;

@ExtendWith(MockitoExtension.class)
@DisplayName("영속성 컨텍스트 비우기 어댑터 단위 테스트")
class ClearPersistenceContextAdapterTest {

    @Mock
    private EntityManager entityManager;

    @Test
    @DisplayName("비우기 전에 내보낸다 — 같은 트랜잭션에서 바꾼 행(예약 선점 등)이 사라지지 않게")
    void flushesBeforeClearing() {
        // given
        ClearPersistenceContextAdapter adapter = new ClearPersistenceContextAdapter(entityManager);

        // when
        adapter.flushAndClear();

        // then
        InOrder inOrder = inOrder(entityManager);
        inOrder.verify(entityManager).flush();
        inOrder.verify(entityManager).clear();
    }
}
