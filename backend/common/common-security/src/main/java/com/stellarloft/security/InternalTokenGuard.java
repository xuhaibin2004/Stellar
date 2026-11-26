package com.stellarloft.security;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

/**
 * 非 dev 环境内部共享密钥 fail-fast 校验工具与组件。
 *
 * <p>各暴露或调用 {@code /internal/**} 的服务在非 dev 环境下必须显式配置 {@code STELLAR_INTERNAL_TOKEN}。
 */
public class InternalTokenGuard implements InitializingBean {

    private final Environment environment;
    private final String token;

    public InternalTokenGuard(Environment environment, String token) {
        this.environment = environment;
        this.token = token;
    }

    @Override
    public void afterPropertiesSet() {
        assertConfiguredOutsideDev(environment, token);
    }

    public static void assertConfiguredOutsideDev(Environment environment, String token) {
        if (SecurityProfiles.isDevOnly(environment)) {
            return;
        }
        if (!StringUtils.hasText(token)) {
            throw new IllegalStateException(
                    "非 dev 环境必须配置 stellar.internal.token（环境变量 STELLAR_INTERNAL_TOKEN）");
        }
    }
}
