package com.stellarloft.governance.config;

import com.stellarloft.security.InternalTokenGuard;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 非 dev 环境治理服务内部共享密钥 fail-fast 校验。
 */
@Configuration
@RequiredArgsConstructor
public class GovernanceSecurityValidationConfig {

    private final Environment environment;

    @Value("${stellar.internal.token:}")
    private String internalToken;

    @PostConstruct
    void validateInternalTokenInNonDev() {
        InternalTokenGuard.assertConfiguredOutsideDev(environment, internalToken);
    }
}
