package com.stellarloft.security;

import com.stellarloft.security.revocation.InMemoryTokenRevocationStore;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class JwtAuthenticationFilterTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    private JwtTokenProvider provider;
    private InMemoryTokenRevocationStore store;
    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        provider = new JwtTokenProvider(properties);
        provider.init();
        store = new InMemoryTokenRevocationStore();
        filter = new JwtAuthenticationFilter(provider, store);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatesValidToken() throws Exception {
        String token = provider.createAccessToken(42L, "USER");

        AtomicBoolean chained = new AtomicBoolean(false);
        filter.doFilter(bearer(token), new MockHttpServletResponse(), (request, response) -> chained.set(true));

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.getPrincipal()).isInstanceOf(AuthPrincipal.class);
        assertThat(((AuthPrincipal) authentication.getPrincipal()).userId()).isEqualTo(42L);
        assertThat(authentication.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
        assertThat(chained).isTrue();
    }

    @Test
    void rejectsBlacklistedToken() throws Exception {
        String token = provider.createAccessToken(42L, "USER");
        Claims claims = provider.parseAccessToken(token);
        store.blacklist(claims.getId(), Duration.ofMinutes(5));

        filter.doFilter(bearer(token), new MockHttpServletResponse(), (request, response) -> {
        });

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void rejectsTokenIssuedBeforeFullRevocation() throws Exception {
        String token = provider.createAccessToken(42L, "USER");
        // 吊销发生在 2 秒后：iat 为秒级精度，该 token 必然早于吊销时刻
        InMemoryTokenRevocationStore revokingStore = new InMemoryTokenRevocationStore(
                Clock.offset(Clock.systemUTC(), Duration.ofSeconds(2)));
        revokingStore.revokeAll(42L, Duration.ofMinutes(30));

        new JwtAuthenticationFilter(provider, revokingStore)
                .doFilter(bearer(token), new MockHttpServletResponse(), (request, response) -> {
                });

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void rejectsTokenWhoseSessionWasRevoked() throws Exception {
        String token = provider.createAccessToken(42L, "USER", "session-1");
        store.revokeSession("session-1", Duration.ofMinutes(30));

        filter.doFilter(bearer(token), new MockHttpServletResponse(), (request, response) -> {
        });

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void keepsOtherSessionsWhenOneSessionIsRevoked() throws Exception {
        store.revokeSession("session-1", Duration.ofMinutes(30));
        String token = provider.createAccessToken(42L, "USER", "session-2");

        filter.doFilter(bearer(token), new MockHttpServletResponse(), (request, response) -> {
        });

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }

    @Test
    void keepsTokenIssuedAfterFullRevocation() throws Exception {
        // 吊销发生在 5 秒前：新签发的 token 不应被误杀
        InMemoryTokenRevocationStore revokingStore = new InMemoryTokenRevocationStore(
                Clock.offset(Clock.systemUTC(), Duration.ofSeconds(-5)));
        revokingStore.revokeAll(42L, Duration.ofMinutes(30));
        String token = provider.createAccessToken(42L, "USER");

        new JwtAuthenticationFilter(provider, revokingStore)
                .doFilter(bearer(token), new MockHttpServletResponse(), (request, response) -> {
                });

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }

    @Test
    void ignoresMissingOrMalformedHeader() throws Exception {
        AtomicBoolean chained = new AtomicBoolean(false);
        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(),
                (request, response) -> chained.set(true));
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        filter.doFilter(bearer("not-a-jwt"), new MockHttpServletResponse(), (request, response) -> {
        });
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(chained).isTrue();
    }

    private static MockHttpServletRequest bearer(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        return request;
    }
}
