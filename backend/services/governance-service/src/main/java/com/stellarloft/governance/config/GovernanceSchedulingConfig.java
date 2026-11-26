package com.stellarloft.governance.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 治理服务调度开关：Outbox relay 与审计对账任务。
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class GovernanceSchedulingConfig {
}
