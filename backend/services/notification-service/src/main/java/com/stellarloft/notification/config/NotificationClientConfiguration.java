package com.stellarloft.notification.config;

import com.stellarloft.notification.client.BlockFeignApi;
import com.stellarloft.notification.client.NotificationMailFeignApi;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * 通知域跨服务 Feign 装配：拉黑校验（stellar-identity）与通知/摘要邮件入队（stellar-mail）。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {BlockFeignApi.class, NotificationMailFeignApi.class})
public class NotificationClientConfiguration {
}
