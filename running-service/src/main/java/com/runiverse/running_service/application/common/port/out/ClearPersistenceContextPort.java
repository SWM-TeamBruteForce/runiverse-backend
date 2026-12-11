package com.runiverse.running_service.application.common.port.out;

public interface ClearPersistenceContextPort {

    // 지금까지 고친 것을 DB에 쓴 뒤 영속성 컨텍스트를 비운다 — 다음 조회가 DB의 지금 값으로 새로 만든다.
    // 같은 트랜잭션에서 잠금 없이 읽은 엔티티가 남아 있으면, 잠그고 다시 읽어도 Hibernate가 행만 잠그고
    // 그 옛 객체를 돌려준다(같은 ID는 객체 하나). 잠근 뒤의 판단이 그사이 다른 트랜잭션의 커밋을 보게 한다
    void flushAndClear();
}
