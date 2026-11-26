package com.stellarloft.identity.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RegistrationPropertiesTest {

    @Test
    void defaultsMatchCurrentPolicy() {
        RegistrationProperties properties = new RegistrationProperties();

        assertThat(properties.isPhoneEnabled()).isFalse();
        assertThat(properties.isEmailCodeRequired()).isTrue();
        assertThat(properties.getCodeTtl()).isEqualTo(Duration.ofMinutes(10));
        assertThat(properties.getResendCooldown()).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.getMaxVerifyAttempts()).isEqualTo(5);
        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void rejectsNonPositiveCodeTtl() {
        RegistrationProperties properties = new RegistrationProperties();
        properties.setCodeTtl(Duration.ZERO);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("code-ttl");
    }

    @Test
    void rejectsNegativeCooldown() {
        RegistrationProperties properties = new RegistrationProperties();
        properties.setResendCooldown(Duration.ofSeconds(-1));

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("resend-cooldown");
    }

    @Test
    void rejectsZeroAttemptsAndQuotas() {
        RegistrationProperties attempts = new RegistrationProperties();
        attempts.setMaxVerifyAttempts(0);
        assertThatThrownBy(attempts::validate).hasMessageContaining("max-verify-attempts");

        RegistrationProperties perEmail = new RegistrationProperties();
        perEmail.setMaxCodesPerEmail(0);
        assertThatThrownBy(perEmail::validate).hasMessageContaining("max-codes-per-email");

        RegistrationProperties perIp = new RegistrationProperties();
        perIp.setMaxCodesPerIp(0);
        assertThatThrownBy(perIp::validate).hasMessageContaining("max-codes-per-ip");
    }
}
