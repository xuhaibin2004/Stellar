package com.stellarloft.identity.config;

import com.stellarloft.identity.client.ModerationAuditFeignApi;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * identity 侧治理审计 Feign 客户端装配。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {ModerationAuditFeignApi.class})
public class GovernanceClientConfiguration {
}
