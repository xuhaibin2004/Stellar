package com.stellarloft.content.config;

import com.stellarloft.content.client.GovernanceSensitiveWordFeignApi;
import com.stellarloft.content.client.ModerationAuditFeignApi;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * content 侧治理 Feign 客户端装配。
 *
 * <p>两个客户端各有独立 {@code contextId} 与子上下文配置：审计写要长超时，词库快照要短超时
 * （必须严格小于 30s 对账周期，否则一次卡住会拖过下一轮）。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {ModerationAuditFeignApi.class, GovernanceSensitiveWordFeignApi.class})
public class GovernanceClientConfiguration {
}
