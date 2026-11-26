package com.stellarloft.mail.gateway.impl;

import jakarta.mail.MessagingException;
import jakarta.mail.Transport;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmtpConnectionPoolTest {

    private final AtomicLong time = new AtomicLong();
    private final Transport transport = mock(Transport.class);

    @Test
    void reusesHealthyExclusiveConnection() throws Exception {
        when(transport.isConnected()).thenReturn(true);
        SmtpConnectionPool pool = new SmtpConnectionPool(1, Duration.ofMillis(50),
                Duration.ofSeconds(10), () -> transport, time::get);

        try (var first = pool.checkout()) {
            assertThat(first.transport()).isSameAs(transport);
        }
        try (var second = pool.checkout()) {
            assertThat(second.transport()).isSameAs(transport);
        }
        pool.close();
        verify(transport).close();
    }

    @Test
    void failedConnectionIsDestroyedAndNotReturned() throws Exception {
        when(transport.isConnected()).thenReturn(false);
        SmtpConnectionPool pool = new SmtpConnectionPool(1, Duration.ofMillis(50),
                Duration.ofSeconds(10), () -> transport, time::get);

        try (var lease = pool.checkout()) {
            lease.destroy();
        }

        verify(transport).close();
    }

    @Test
    void expiredIdleConnectionIsReplaced() throws Exception {
        Transport fresh = mock(Transport.class);
        when(transport.isConnected()).thenReturn(true);
        when(fresh.isConnected()).thenReturn(true);
        AtomicLong sequence = new AtomicLong();
        SmtpConnectionPool pool = new SmtpConnectionPool(1, Duration.ofMillis(50),
                Duration.ofSeconds(1), () -> sequence.getAndIncrement() == 0 ? transport : fresh, time::get);

        try (var ignored = pool.checkout()) {
            time.set(Duration.ofSeconds(2).toNanos());
        }
        try (var lease = pool.checkout()) {
            assertThat(lease.transport()).isSameAs(fresh);
        }

        verify(transport).close();
        verify(fresh, never()).close();
        pool.close();
    }

    @Test
    void checkoutWaitIsBounded() throws Exception {
        when(transport.isConnected()).thenReturn(true);
        SmtpConnectionPool pool = new SmtpConnectionPool(1, Duration.ofMillis(10),
                Duration.ofSeconds(10), () -> transport, time::get);
        try (var lease = pool.checkout()) {
            assertThatThrownBy(pool::checkout).isInstanceOf(MessagingException.class);
        }
        pool.close();
    }
}
