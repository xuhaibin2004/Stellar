package com.stellarloft.notification.config;

import com.stellarloft.notification.client.BlockFeignApi;
import com.stellarloft.notification.client.GovernanceSensitiveWordFeignApi;
import com.stellarloft.notification.client.NotificationMailFeignApi;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * 通知域跨服务 Feign 装配：拉黑校验（stellar-identity）、通知/摘要邮件入队（stellar-mail）
 * 与动态词库快照（stellar-governance）。
 *
 * <p>三个客户端各有独立 {@code contextId} 与子上下文配置：拉黑校验要 fail-closed 的短超时、
 * 邮件入队要长超时、词库快照要短于 30s 对账周期的超时。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {
        BlockFeignApi.class, NotificationMailFeignApi.class, GovernanceSensitiveWordFeignApi.class})
public class NotificationClientConfiguration {
}
