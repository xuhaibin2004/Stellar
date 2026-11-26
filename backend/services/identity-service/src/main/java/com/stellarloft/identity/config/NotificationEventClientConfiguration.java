package com.stellarloft.identity.config;

import com.stellarloft.identity.client.NotificationEventFeignApi;
import com.stellarloft.identity.client.NotificationStreamFeignApi;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * 通知事件转发客户端装配：注册指向 stellar-notification 的 Feign 客户端。
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {NotificationEventFeignApi.class, NotificationStreamFeignApi.class})
public class NotificationEventClientConfiguration {
}
