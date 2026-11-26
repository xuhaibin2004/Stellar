package com.stellarloft.identity.config;

import feign.Logger;
import feign.Request;
import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.util.StringUtils;

import java.util.concurrent.TimeUnit;

/** stellar-notification SSE 断开专用 Feign 子上下文：内部令牌 + 短超时。 */
public class NotificationStreamFeignSupportConfig {

    @Bean
    public RequestInterceptor notificationStreamInternalTokenRequestInterceptor(
            CoreInternalProperties internalProperties) {
        return template -> {
            String token = internalProperties.getToken();
            if (StringUtils.hasText(token)) {
                template.header(CoreInternalProperties.HEADER_NAME, token);
            }
        };
    }

    @Bean
    public Logger.Level notificationStreamFeignLoggerLevel() {
        return Logger.Level.NONE;
    }

    @Bean
    public Request.Options notificationStreamFeignOptions() {
        return new Request.Options(2, TimeUnit.SECONDS, 3, TimeUnit.SECONDS, true);
    }
}
