package com.stellarloft.identity.domain.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PkceUtilsTest {

    @Test
    void generatesHighEntropyUrlSafeStateAndVerifier() {
        String state1 = PkceUtils.generateState();
        String state2 = PkceUtils.generateState();
        String verifier = PkceUtils.generateCodeVerifier();

        assertThat(state1).hasSize(43).matches("^[A-Za-z0-9_-]+$");
        assertThat(state1).isNotEqualTo(state2);
        assertThat(verifier).hasSize(43).matches("^[A-Za-z0-9_-]+$");
    }

    @Test
    void computesRfc7636S256ChallengeVector() {
        // RFC 7636 Appendix B 标准测试向量
        String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
        String expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

        assertThat(PkceUtils.s256Challenge(verifier)).isEqualTo(expected);
    }

    @Test
    void rejectsBlankCodeVerifier() {
        assertThatThrownBy(() -> PkceUtils.s256Challenge(" "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
