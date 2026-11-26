package com.stellarloft.mail.config;

import com.stellarloft.security.InternalTokenGuard;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 非 dev 环境内部共享密钥 fail-fast 启动校验：
 * 缺省配置 {@code stellar.internal.token} / {@code STELLAR_INTERNAL_TOKEN} 时拒绝启动。
 * 作为独立 {@code @Configuration} 类注册，不影响历史 {@code @WebMvcTest} 切片。
 */
@Configuration
@RequiredArgsConstructor
@EnableConfigurationProperties(MailInternalProperties.class)
public class InternalSecurityValidationConfig {

    private final MailInternalProperties internalProperties;
    private final Environment environment;

    @PostConstruct
    void validateInternalTokenInNonDev() {
        InternalTokenGuard.assertConfiguredOutsideDev(environment, internalProperties.getToken());
    }
}