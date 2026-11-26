package com.stellarloft.content.client;

import feign.Logger;
import feign.RequestInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.util.StringUtils;

/**
 * content 侧 identity Feign 专属子上下文配置：注入 {@code X-Internal-Token}，不污染全局上下文。
 *
 * <p>刻意不加 {@code @Configuration}：它只应被 Feign 的 child context 加载；
 * 一旦被组件扫描进主上下文，这个拦截器就会作用到所有 Feign 客户端上。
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
