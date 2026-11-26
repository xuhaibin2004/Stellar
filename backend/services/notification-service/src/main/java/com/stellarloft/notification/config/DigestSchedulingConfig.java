package com.stellarloft.notification.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 通知摘要调度开关。
 *
 * <p>只负责开启本模块的摘要扫描；不要加到启动类（保持入口干净），
 * 也不要把 {@code @EnableScheduling} 放到 {@code AsyncConfig}（异步与调度职责分开）。
 */
@Configuration
@EnableScheduling
public class DigestSchedulingConfig {
}
