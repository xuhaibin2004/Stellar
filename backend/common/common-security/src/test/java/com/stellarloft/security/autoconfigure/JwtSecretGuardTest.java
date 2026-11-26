package com.stellarloft.security.autoconfigure;

import com.stellarloft.security.JwtProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtSecretGuardTest {

    private static JwtProperties properties(String secret) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        return properties;
    }

    private static MockEnvironment env(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    @Test
    void allowsDevDefaultSecretInDevProfile() {
        JwtSecretGuard guard = new JwtSecretGuard(properties(JwtSecretGuard.DEV_DEFAULT_SECRET), env("dev"));

        assertThatCode(guard::afterPropertiesSet).doesNotThrowAnyException();
    }

    @Test
    void rejectsDevDefaultSecretWhenDevIsCombinedWithCloud() {
        JwtSecretGuard guard = new JwtSecretGuard(properties(JwtSecretGuard.DEV_DEFAULT_SECRET),
                env("dev", "cloud"));

        assertThatThrownBy(guard::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STELLAR_JWT_SECRET");
    }

    @Test
    void rejectsDevDefaultSecretOutsideDev() {
        JwtSecretGuard guard = new JwtSecretGuard(properties(JwtSecretGuard.DEV_DEFAULT_SECRET), env("prod"));

        assertThatThrownBy(guard::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STELLAR_JWT_SECRET");
    }

    @Test
    void rejectsShortSecretOutsideDev() {
        JwtSecretGuard guard = new JwtSecretGuard(properties("short-secret"), env("prod"));

        assertThatThrownBy(guard::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32");
    }

    @Test
    void rejectsBlankSecretOutsideDev() {
        JwtSecretGuard guard = new JwtSecretGuard(properties("  "), env("prod"));

        assertThatThrownBy(guard::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STELLAR_JWT_SECRET");
    }

    @Test
    void acceptsStrongSecretOutsideDev() {
        JwtSecretGuard guard = new JwtSecretGuard(
                properties("a-very-long-production-secret-value-0123456789"), env("prod"));

        assertThatCode(guard::afterPropertiesSet).doesNotThrowAnyException();
    }

    @Test
    void devDefaultConstantMatchesRepositoryFallback() {
        // 该常量必须与 application-dev.yml 的兜底值字面量一致，否则守卫失效
        assertThat(JwtSecretGuard.DEV_DEFAULT_SECRET).isEqualTo("dev-only-secret-key-0123456789abcdef0123456789abcdef");
    }
}
