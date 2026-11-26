package com.stellarloft.governance.client;

import feign.Logger;
import feign.RequestInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.util.StringUtils;

/**
 * governance 侧 identity Feign 专属子上下文配置：注入 {@code X-Internal-Token}。
 *
 * <p>不加 {@code @Configuration}，避免被主上下文扫描后污染其它 Feign 客户端。
 */
public class UserFeignSupportConfig {

    static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";

    @Bean
    public RequestInterceptor identityInternalTokenRequestInterceptor(
            @Value("${stellar.internal.token:}") String token) {
        return template -> {
            if (StringUtils.hasText(token)) {
                template.header(INTERNAL_TOKEN_HEADER, token);
            }
        };
    }

    @Bean
    public Logger.Level identityFeignLoggerLevel() {
        return Logger.Level.NONE;
    }
}
