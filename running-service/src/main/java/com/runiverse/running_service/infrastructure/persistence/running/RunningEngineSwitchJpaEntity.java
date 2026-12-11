package com.runiverse.running_service.infrastructure.persistence.running;

import com.runiverse.running_service.domain.running.engine.vo.RunningEngine;
import com.runiverse.running_service.infrastructure.persistence.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Check;

// 엔진 스위치(D-102) — 도메인 테이블이 아니라 운영 설정 테이블이다. 행은 배포 SQL이 넣고 값은 운영이 SQL로 바꾼다
// (전환 · 되돌리기 점검 뒤 UPDATE 한 줄, 재배포 없음). 앱은 읽기만 해서 생성 메서드를 두지 않는다.
// 행이 하나뿐이어야 모든 인스턴스가 같은 값을 본다 — PK를 1로 묶는다
@Getter
@Entity
@Table(name = "running_engine_switch")
@Check(name = "ck_running_engine_switch_single_row", constraints = "running_engine_switch_id = 1")
@Check(name = "ck_running_engine_switch_engine", constraints = "engine in ('LEGACY', 'SESSION')")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RunningEngineSwitchJpaEntity extends BaseTimeEntity {

    public static final short SINGLE_ROW_ID = 1;

    @Id
    @Column(name = "running_engine_switch_id", nullable = false, updatable = false)
    private Short runningEngineSwitchId;

    @Enumerated(EnumType.STRING)
    @Column(name = "engine", nullable = false, length = 20)
    private RunningEngine engine;
}
