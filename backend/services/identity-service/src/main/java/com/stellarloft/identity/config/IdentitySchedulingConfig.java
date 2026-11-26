package com.stellarloft.identity.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * identity 的调度开关。
 *
 * <p>identity 此前没有任何定时任务，因此也没有 {@code @EnableScheduling}；
 * 会话/审计清理任务（{@code IdentityDataCleanupJob}）需要它。
 *
 * <p>纪律（与 mail-service、notification-service 一致）：调度单独一个配置类，
 * 不要挂到启动类或其它 {@code @Configuration} 上，避免以后加异步线程池时两者纠缠。
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class IdentitySchedulingConfig {
}
