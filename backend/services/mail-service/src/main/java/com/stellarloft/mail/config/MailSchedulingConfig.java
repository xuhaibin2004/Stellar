package com.stellarloft.mail.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 邮件服务定时调度开关。
 *
 * <p>本类只负责开启调度；{@code MailProperties} 注册由 {@code MailConfig} 负责。
 * 独立配置类可使 {@code @WebMvcTest} 切片自动跳过调度器加载。
 */
@Configuration
@EnableScheduling
public class MailSchedulingConfig {
}
