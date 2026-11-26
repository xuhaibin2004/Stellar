package com.stellarloft.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityProfilesTest {

    private static MockEnvironment env(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    @Test
    void devOnlyIsAllowed() {
        assertThat(SecurityProfiles.isDevOnly(env("dev"))).isTrue();
        assertThat(SecurityProfiles.isDevOnly(env("dev", "test"))).isTrue();
    }

    @Test
    void devCombinedWithProductionLikeProfileIsNotDevOnly() {
        assertThat(SecurityProfiles.isDevOnly(env("dev", "cloud"))).isFalse();
        assertThat(SecurityProfiles.isDevOnly(env("dev", "prod"))).isFalse();
        assertThat(SecurityProfiles.isDevOnly(env("dev", "production"))).isFalse();
        assertThat(SecurityProfiles.isDevOnly(env("dev", "staging"))).isFalse();
    }

    @Test
    void nonDevProfilesAreNotDevOnly() {
        assertThat(SecurityProfiles.isDevOnly(env("cloud"))).isFalse();
        assertThat(SecurityProfiles.isDevOnly(env("prod"))).isFalse();
    }
}
