package com.stellarloft.identity.config;

import com.stellarloft.identity.client.ContentAccountFeignApi;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableFeignClients(clients = ContentAccountFeignApi.class)
@EnableConfigurationProperties(CoreInternalProperties.class)
public class ContentFeignConfiguration {
}
