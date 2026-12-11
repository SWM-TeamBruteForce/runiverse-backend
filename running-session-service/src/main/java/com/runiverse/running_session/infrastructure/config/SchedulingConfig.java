package com.runiverse.running_session.infrastructure.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// 예약 타이머(JobTimerAdapter)와 밀린 예약 훑기(OverdueJobSweeper)가 이 스케줄러를 탄다
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
