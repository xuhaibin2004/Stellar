package com.stellarloft.content.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * content 服务的调度开关：浏览回刷与每日配额清理共用。
 *
 * <p>不要挂到 {@code ViewBufferingConfig} 上：关闭浏览缓冲时配额清理仍需运行。
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ContentSchedulingConfig {
}
