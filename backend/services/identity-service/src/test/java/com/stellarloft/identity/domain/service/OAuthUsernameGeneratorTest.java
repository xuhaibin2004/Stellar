package com.stellarloft.identity.domain.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OAuthUsernameGeneratorTest {

    private static final String USERNAME_REGEX = "^[a-z0-9_]{3,20}$";

    @Test
    void normalizesGitHubLoginIntoValidUsername() {
        assertThat(OAuthUsernameGenerator.normalizeBaseUsername("Octo-Cat")).isEqualTo("octo_cat");
        assertThat(OAuthUsernameGenerator.normalizeBaseUsername("ab")).isEqualTo("gh_ab");
        assertThat(OAuthUsernameGenerator.normalizeBaseUsername("---")).isEqualTo("gh_user");
        assertThat(OAuthUsernameGenerator.normalizeBaseUsername("very-long-github-username-exceeding-limit"))
                .matches(USERNAME_REGEX)
                .hasSizeLessThanOrEqualTo(20);
    }

    @Test
    void appendsRandomSuffixWithinLengthLimit() {
        String candidate = OAuthUsernameGenerator.withRandomSuffix("very_long_username_20");
        assertThat(candidate).matches(USERNAME_REGEX).hasSizeLessThanOrEqualTo(20);
        assertThat(OAuthUsernameGenerator.fallbackUsername()).matches(USERNAME_REGEX);
    }

    @Test
    void sanitizesAvatarUrlToAllowHttpsOnly() {
        assertThat(OAuthUsernameGenerator.sanitizeAvatarUrl("https://avatars.githubusercontent.com/u/123?v=4"))
                .isEqualTo("https://avatars.githubusercontent.com/u/123?v=4");
        assertThat(OAuthUsernameGenerator.sanitizeAvatarUrl("http://avatars.githubusercontent.com/u/123")).isNull();
        assertThat(OAuthUsernameGenerator.sanitizeAvatarUrl("javascript:alert(1)")).isNull();
        assertThat(OAuthUsernameGenerator.sanitizeAvatarUrl("   ")).isNull();
    }

    @Test
    void normalizesNicknameAndBioWithTruncation() {
        assertThat(OAuthUsernameGenerator.normalizeNickname("  Alice  ", "alice_gh", "alice_gh"))
                .isEqualTo("Alice");
        assertThat(OAuthUsernameGenerator.normalizeNickname(" ", "alice-gh", "alice_gh"))
                .isEqualTo("alice-gh");
        assertThat(OAuthUsernameGenerator.normalizeNickname("a".repeat(50), "x", "x"))
                .hasSize(32);
        assertThat(OAuthUsernameGenerator.normalizeBio("   ")).isNull();
        assertThat(OAuthUsernameGenerator.normalizeBio("b".repeat(300))).hasSize(255);
    }
}
