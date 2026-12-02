package com.stellarloft.identity.config;

import com.stellarloft.identity.client.GovernanceAccountFeignApi;
import com.stellarloft.identity.client.GovernanceSensitiveWordFeignApi;
import com.stellarloft.identity.client.ModerationAuditFeignApi;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * identity 侧治理 Feign 客户端装配。
 *
 * <p>三个客户端各有独立 {@code contextId} 与子上下文配置：注销清理要长超时、
 * 审计写要重试、词库快照要短于 30s 对账周期的超时（见 {@link SensitiveWordFeignSupportConfig}）。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {
        GovernanceAccountFeignApi.class, ModerationAuditFeignApi.class, GovernanceSensitiveWordFeignApi.class})
public class GovernanceClientConfiguration {
}
