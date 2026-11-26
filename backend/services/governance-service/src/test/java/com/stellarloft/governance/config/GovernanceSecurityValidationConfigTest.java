package com.stellarloft.governance.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class GovernanceSecurityValidationConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Configuration(proxyBeanMethods = false)
    @Import(GovernanceSecurityValidationConfig.class)
    static class TestConfig {
    }

    @Test
    void allowsMissingInternalTokenInDev() {
        runner.withPropertyValues("spring.profiles.active=dev")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void rejectsMissingInternalTokenOutsideDev() {
        runner.withPropertyValues("spring.profiles.active=prod")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("STELLAR_INTERNAL_TOKEN");
                });
    }

    @Test
    void acceptsConfiguredInternalTokenOutsideDev() {
        runner.withPropertyValues("spring.profiles.active=prod", "stellar.internal.token=internal")
                .run(context -> assertThat(context).hasNotFailed());
    }
}
