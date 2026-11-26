package com.stellarloft.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InternalTokenGuardTest {

    @Test
    void allowsBlankTokenInDevProfile() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");

        assertThatCode(() -> new InternalTokenGuard(env, "").afterPropertiesSet())
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsBlankTokenOutsideDev() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        assertThatThrownBy(() -> new InternalTokenGuard(env, " ").afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STELLAR_INTERNAL_TOKEN");
    }

    @Test
    void rejectsBlankTokenWhenDevIsCombinedWithCloud() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev", "cloud");

        assertThatThrownBy(() -> new InternalTokenGuard(env, " ").afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STELLAR_INTERNAL_TOKEN");
    }

    @Test
    void acceptsNonBlankTokenOutsideDev() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        assertThatCode(() -> new InternalTokenGuard(env, "strong-internal-token").afterPropertiesSet())
                .doesNotThrowAnyException();
    }
}
