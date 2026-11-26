package com.stellarloft.identity.config;

import feign.Logger;
import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.util.StringUtils;

/**
 * stellar-mail Feign 专属子上下文配置：不污染全局上下文，且锁定 NONE 日志级别。
 */
public class IdentityMailFeignSupportConfig {

    @Bean
    public RequestInterceptor identityInternalTokenRequestInterceptor(CoreInternalProperties internalProperties) {
        return template -> {
            String token = internalProperties.getToken();
            if (StringUtils.hasText(token)) {
                template.header(CoreInternalProperties.HEADER_NAME, token);
            }
        };
    }

    @Bean
    public Logger.Level identityMailFeignLoggerLevel() {
        return Logger.Level.NONE;
    }
}
