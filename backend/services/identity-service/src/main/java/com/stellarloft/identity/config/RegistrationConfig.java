package com.stellarloft.identity.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 注册方式配置装配（镜像 {@code AccountExportConfig} 的最小注册方式）。
 *
 * <p>{@code RegistrationProperties} 不是 {@code @Component}：属性类与装配分离，
 * 避免被 {@code @ConfigurationPropertiesScan} 或组件扫描重复注册。
 */
@Configuration
@EnableConfigurationProperties(RegistrationProperties.class)
public class RegistrationConfig {
}
