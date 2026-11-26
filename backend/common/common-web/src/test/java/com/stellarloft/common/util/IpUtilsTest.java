package com.stellarloft.common.util;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class IpUtilsTest {

    @Test
    void prefersValidForwardedIp() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "203.0.113.7");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void takesFirstSegmentOfMultiValueHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "203.0.113.7, 10.0.0.2, 10.0.0.3");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void skipsInvalidSegmentsBeforeValidClient() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "unknown, 203.0.113.7, 10.0.0.2");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void prefersXRealIpWhenForwardedHeaderIsMissing() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Real-IP", "203.0.113.7");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void prefersXRealIpWhenForwardedHeaderHasNoValidLiteral() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "unknown, evil.example.com");
        request.addHeader("X-Real-IP", "203.0.113.7");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void prefersForwardedOverXRealIp() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "203.0.113.7");
        request.addHeader("X-Real-IP", "198.51.100.9");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void fallsBackToRemoteAddrWhenForwardedIsNotAnIpLiteral() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        // 客户端塞入域名 / 垃圾串：形态校验拒绝，回退直连地址
        request.addHeader("X-Forwarded-For", "evil.example.com");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("10.0.0.1");
    }

    @Test
    void fallsBackToRemoteAddrWhenForwardedIsBlank() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "   ");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("10.0.0.1");
    }

    @Test
    void acceptsIpv6Literal() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "2001:db8::1");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("2001:db8::1");
    }

    @Test
    void acceptsIpv4MappedIpv6Literal() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "::ffff:203.0.113.7");
        request.setRemoteAddr("10.0.0.1");

        assertThat(IpUtils.getClientIp(request)).isEqualTo("::ffff:203.0.113.7");
    }

    @Test
    void returnsUnknownWhenNothingIsUsable() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "not-an-ip");
        request.setRemoteAddr("not-an-ip-either");

        assertThat(IpUtils.getClientIp(request)).isEqualTo(IpUtils.UNKNOWN);
        assertThat(IpUtils.getClientIpOrNull(request)).isNull();
    }

    @Test
    void rejectsOverlongAndMalformedLiterals() {
        assertThat(IpUtils.isIpLiteral(null)).isFalse();
        assertThat(IpUtils.isIpLiteral("")).isFalse();
        assertThat(IpUtils.isIpLiteral("256.1.1.1")).isFalse();
        assertThat(IpUtils.isIpLiteral("1.2.3")).isFalse();
        assertThat(IpUtils.isIpLiteral("a".repeat(60))).isFalse();
        assertThat(IpUtils.isIpLiteral("1.2.3.4")).isTrue();
    }
}
