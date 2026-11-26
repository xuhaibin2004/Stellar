package com.stellarloft.identity.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 注册账号导出配置，镜像 MailConfig 的最小注册方式。 */
@Configuration
@EnableConfigurationProperties(AccountExportProperties.class)
public class AccountExportConfig {
}
