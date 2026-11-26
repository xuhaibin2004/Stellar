package com.stellarloft.common.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccountMaskTest {

    @Test
    void masksEmailKeepingDomain() {
        String masked = AccountMask.mask("alice@example.com");

        assertThat(masked).isEqualTo("a***@example.com");
        assertThat(masked).doesNotContain("alice");
    }

    @Test
    void masksPhoneKeepingPrefixAndSuffix() {
        String masked = AccountMask.mask("13812345678");

        assertThat(masked).isEqualTo("138****5678");
        assertThat(masked).doesNotContain("13812345678");
    }

    @Test
    void masksUsernameKeepingFirstTwoChars() {
        String masked = AccountMask.mask("stellar_dev");

        assertThat(masked).isEqualTo("st***");
        assertThat(masked).doesNotContain("ellar");
    }

    @Test
    void hidesShortUsernameEntirely() {
        assertThat(AccountMask.mask("ab")).isEqualTo("***");
        assertThat(AccountMask.mask("a")).isEqualTo("***");
    }

    @Test
    void returnsEmptyForBlankInput() {
        assertThat(AccountMask.mask(null)).isEmpty();
        assertThat(AccountMask.mask("   ")).isEmpty();
    }

    @Test
    void trimsBeforeMasking() {
        assertThat(AccountMask.mask("  stellar_dev  ")).isEqualTo("st***");
    }
}
