package com.stellarloft.security;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * 密钥守卫的 profile 判定。
 *
 * <p>只有「仅 dev」才允许使用源码兜底密钥；只要同时激活 cloud / prod / production / staging，
 * 就必须按生产口径提供 JWT、Internal、TOTP 密钥。这样 {@code SPRING_PROFILES_ACTIVE=dev,cloud}
 * 不会再让三道守卫同时失效。
 */
public final class SecurityProfiles {

    private static final Profiles DEV = Profiles.of("dev");
    private static final Profiles PRODUCTION_LIKE = Profiles.of("cloud", "prod", "production", "staging");

    public static boolean isDevOnly(Environment environment) {
        return environment.acceptsProfiles(DEV) && !environment.acceptsProfiles(PRODUCTION_LIKE);
    }

    private SecurityProfiles() {
    }
}
