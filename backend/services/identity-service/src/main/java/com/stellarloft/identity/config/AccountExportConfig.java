package com.stellarloft.identity.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** 注册账号导出配置，镜像 MailConfig 的最小注册方式。 */
@Configuration
@EnableConfigurationProperties(AccountExportProperties.class)
public class AccountExportConfig {
    @Bean("accountExportExecutor")
    ThreadPoolTaskExecutor accountExportExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(32);
        executor.setThreadNamePrefix("account-export-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        return executor;
    }
}
