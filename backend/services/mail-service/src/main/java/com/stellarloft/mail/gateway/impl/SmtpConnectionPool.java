package com.stellarloft.mail.gateway.impl;

import jakarta.mail.MessagingException;
import jakarta.mail.Transport;

import java.io.Closeable;
import java.time.Duration;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** 独占 checkout 的有界 SMTP 连接池；同一 Transport 绝不会被并发共享。 */
final class SmtpConnectionPool implements Closeable {

    private final BlockingQueue<Transport> idle = new LinkedBlockingQueue<>();
    private final Map<Transport, Long> connectedAt = Collections.synchronizedMap(new IdentityHashMap<>());
    private final Semaphore permits;
    private final TransportFactory factory;
    private final LongSupplier nanoTime;
    private final long checkoutTimeoutNanos;
    private final long maxAgeNanos;
    private volatile boolean closed;

    @FunctionalInterface
    interface TransportFactory {
        Transport create() throws MessagingException;
    }

    SmtpConnectionPool(int size, Duration checkoutTimeout, Duration maxConnectionAge,
                      TransportFactory factory, LongSupplier nanoTime) {
        if (size < 1 || checkoutTimeout.isNegative() || maxConnectionAge.isNegative()) {
            throw new IllegalArgumentException("SMTP 池大小与超时配置无效");
        }
        this.permits = new Semaphore(size);
        this.factory = factory;
        this.nanoTime = nanoTime;
        this.checkoutTimeoutNanos = Math.max(1, checkoutTimeout.toNanos());
        this.maxAgeNanos = maxConnectionAge.toNanos();
    }

    Lease checkout() throws MessagingException {
        if (closed) {
            throw new MessagingException("SMTP 连接池已关闭");
        }
        try {
            if (!permits.tryAcquire(checkoutTimeoutNanos, TimeUnit.NANOSECONDS)) {
                throw new MessagingException("SMTP 连接池 checkout 超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MessagingException("SMTP 连接池 checkout 被中断", e);
        }
        try {
            Transport transport = idle.poll();
            while (transport != null) {
                if (healthy(transport, nanoTime.getAsLong())) {
                    return new Lease(transport, nanoTime.getAsLong());
                }
                destroy(transport);
                transport = idle.poll();
            }
            Transport created = factory.create();
            connectedAt.put(created, nanoTime.getAsLong());
            return new Lease(created, nanoTime.getAsLong());
        } catch (MessagingException | RuntimeException e) {
            permits.release();
            throw e;
        }
    }

    private boolean healthy(Transport transport, long now) {
        Long since = connectedAt.get(transport);
        return transport.isConnected() && since != null && now - since <= maxAgeNanos;
    }

    final class Lease implements AutoCloseable {
        private final Transport transport;
        private final long acquiredAt;
        private boolean returned;

        private Lease(Transport transport, long acquiredAt) {
            this.transport = transport;
            this.acquiredAt = acquiredAt;
        }

        Transport transport() {
            return transport;
        }

        void destroy() {
            if (!returned) {
                SmtpConnectionPool.this.destroy(transport);
                returned = true;
                permits.release();
            }
        }

        @Override
        public void close() {
            if (returned) {
                return;
            }
            returned = true;
            if (!closed && healthy(transport, nanoTime.getAsLong())
                    && nanoTime.getAsLong() - acquiredAt <= maxAgeNanos) {
                idle.add(transport);
            } else {
                SmtpConnectionPool.this.destroy(transport);
            }
            permits.release();
        }
    }

    private void destroy(Transport transport) {
        connectedAt.remove(transport);
        try {
            transport.close();
        } catch (MessagingException ignored) {
            // 关闭失败后直接丢弃，绝不回池。
        }
    }

    @Override
    public void close() {
        closed = true;
        Transport transport;
        while ((transport = idle.poll()) != null) {
            destroy(transport);
        }
    }
}
