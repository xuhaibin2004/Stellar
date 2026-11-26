package com.stellarloft.identity.config;

import feign.Logger;
import feign.Request;
import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.util.StringUtils;

import java.util.concurrent.TimeUnit;

/** stellar-notification 专属 Feign 子上下文：内部令牌 + 长读超时。 */
public class NotificationFeignSupportConfig {

    @Bean
    public RequestInterceptor notificationInternalTokenRequestInterceptor(CoreInternalProperties internalProperties) {
        return template -> {
            String token = internalProperties.getToken();
            if (StringUtils.hasText(token)) {
                template.header(CoreInternalProperties.HEADER_NAME, token);
            }
        };
    }

    @Bean
    public Logger.Level notificationFeignLoggerLevel() {
        return Logger.Level.NONE;
    }

    @Bean
    public Request.Options notificationFeignOptions() {
        return new Request.Options(2, TimeUnit.SECONDS, 120, TimeUnit.SECONDS, true);
    }
}
