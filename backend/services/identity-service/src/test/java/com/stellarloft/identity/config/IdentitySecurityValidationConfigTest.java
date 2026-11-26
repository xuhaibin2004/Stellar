package com.stellarloft.identity.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class IdentitySecurityValidationConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Configuration(proxyBeanMethods = false)
    @Import(IdentitySecurityValidationConfig.class)
    static class TestConfig {
    }

    @Test
    void allowsMissingSecretsInDevProfile() {
        runner.withPropertyValues("spring.profiles.active=dev")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void rejectsMissingSecretsWhenDevIsCombinedWithCloud() {
        runner.withPropertyValues("spring.profiles.active=dev,cloud")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("STELLAR_INTERNAL_TOKEN");
                });
    }

    @Test
    void rejectsMissingInternalTokenOutsideDev() {
        runner.withPropertyValues("spring.profiles.active=prod", "stellar.security.totp-key=abc")
                .run(context -> {
                    assertThat(context).hasFailed();
                    // 校验异常被 Spring 包了一层 BeanCreationException：用整条堆栈文案断言
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("STELLAR_INTERNAL_TOKEN");
                });
    }

    @Test
    void rejectsMissingTotpKeyOutsideDev() {
        runner.withPropertyValues("spring.profiles.active=prod", "stellar.internal.token=internal")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("STELLAR_TOTP_KEY");
                });
    }

    @Test
    void acceptsBothConfiguredOutsideDev() {
        runner.withPropertyValues("spring.profiles.active=prod",
                        "stellar.internal.token=internal", "stellar.security.totp-key=totp-secret")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void rejectsGitHubOAuthEnabledWithoutClientSecret() {
        runner.withPropertyValues("spring.profiles.active=dev",
                        "stellar.oauth.github.enabled=true",
                        "stellar.oauth.github.client-id=cid-1",
                        "stellar.oauth.github.redirect-uri=http://localhost:5173/oauth/github/callback")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("STELLAR_OAUTH_GITHUB_CLIENT_SECRET");
                });
    }

    @Test
    void acceptsGitHubOAuthWhenAllRequiredCredentialsConfigured() {
        runner.withPropertyValues("spring.profiles.active=dev",
                        "stellar.oauth.github.enabled=true",
                        "stellar.oauth.github.client-id=cid-1",
                        "stellar.oauth.github.client-secret=csec-1",
                        "stellar.oauth.github.redirect-uri=http://localhost:5173/oauth/github/callback")
                .run(context -> assertThat(context).hasNotFailed());
    }
}
