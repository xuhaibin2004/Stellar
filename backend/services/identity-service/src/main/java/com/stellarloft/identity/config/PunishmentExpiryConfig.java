package com.stellarloft.identity.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 到期解封 / 解禁的配置装配（镜像 {@code RegistrationConfig} 的最小注册方式）。
 *
 * <p>{@code PunishmentExpiryProperties} 不是 {@code @Component}：属性类与装配分离，
 * 避免被 {@code @ConfigurationPropertiesScan} 或组件扫描重复注册。
 */
@Configuration
@EnableConfigurationProperties(PunishmentExpiryProperties.class)
public class PunishmentExpiryConfig {

    /**
     * 到期判定的时钟。
     *
     * <p><b>刻意用系统默认时区，而不是 {@code Asia/Shanghai}</b>：{@code UserServiceImpl.ban/mute}
     * 写入 {@code banned_until} / {@code muted_until} 时用的是 {@code LocalDateTime.now()}（系统默认时区）。
     * 如果这里换成固定时区，而容器 JVM 跑在 UTC（常见默认），两者会差出整个时区偏移——
     * 结果就是「封禁 7 天」被提前 8 小时解除，或者晚 8 小时才解除。判定口径必须与写入口径一致。
     *
     * <p>注入 Clock 的目的是<b>可测性</b>（单测用固定时钟，不 sleep），不是改时区。
     */
    @Bean
    public Clock identityClock() {
        return Clock.systemDefaultZone();
    }
}
