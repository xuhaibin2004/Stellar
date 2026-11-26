package com.stellarloft.identity.support;

import com.stellarloft.identity.domain.service.OAuthProviders;
import com.stellarloft.identity.support.OAuthStateStore.OAuthStatePayload;
import com.stellarloft.identity.support.OAuthStateStore.OAuthStatePurpose;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryOAuthStateStoreTest {

    @Test
    void consumesStateExactlyOnce() {
        InMemoryOAuthStateStore store = new InMemoryOAuthStateStore();
        OAuthStatePayload payload = new OAuthStatePayload(
                OAuthProviders.GITHUB, OAuthStatePurpose.LOGIN, null, "verifier-1");

        store.save("state-abc", payload, Duration.ofMinutes(5));

        assertThat(store.consume("state-abc")).contains(payload);
        // 二次消费必须返回空（防重放）
        assertThat(store.consume("state-abc")).isEmpty();
    }

    @Test
    void rejectsExpiredStateUsingInjectedClock() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-21T12:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        InMemoryOAuthStateStore store = new InMemoryOAuthStateStore(mutableClock);
        OAuthStatePayload payload = new OAuthStatePayload(
                OAuthProviders.GITHUB, OAuthStatePurpose.BIND, 42L, "verifier-2");

        store.save("state-exp", payload, Duration.ofSeconds(60));
        now.set(now.get().plusSeconds(61));

        assertThat(store.consume("state-exp")).isEmpty();
    }
}
