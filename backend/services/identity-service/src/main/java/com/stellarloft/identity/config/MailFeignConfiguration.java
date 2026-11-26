package com.stellarloft.identity.config;

import com.stellarloft.identity.client.AccountMailFeignApi;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * identity 侧 Feign 客户端配置：只启用邮件 RPC 与所需属性。
 */
@Configuration
@EnableFeignClients(clients = {AccountMailFeignApi.class})
@EnableConfigurationProperties({MailClientProperties.class, CoreInternalProperties.class})
public class MailFeignConfiguration {
}
