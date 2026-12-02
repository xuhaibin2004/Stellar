package com.stellarloft.notification.config;

import feign.RequestInterceptor;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class RequestIdFeignConfiguration {

    @Bean
    RequestInterceptor requestIdFeignInterceptor() {
        return template -> {
            String requestId = MDC.get("requestId");
            if (requestId != null && !requestId.isBlank()) {
                template.header("X-Request-Id", requestId);
            }
        };
    }
}
