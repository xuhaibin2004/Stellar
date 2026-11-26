package com.stellarloft.identity.config;

import com.stellarloft.identity.client.NotificationAccountFeignApi;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableFeignClients(clients = NotificationAccountFeignApi.class)
@EnableConfigurationProperties(CoreInternalProperties.class)
public class NotificationFeignConfiguration {
}
