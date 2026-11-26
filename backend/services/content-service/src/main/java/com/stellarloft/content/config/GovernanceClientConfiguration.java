package com.stellarloft.content.config;

import com.stellarloft.content.client.ModerationAuditFeignApi;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * content 侧治理审计 Feign 客户端装配。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {ModerationAuditFeignApi.class})
public class GovernanceClientConfiguration {
}
