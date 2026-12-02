package com.stellarloft.common.redis;

import java.time.Duration;
import java.util.Optional;

public interface LeaseLock<L extends LeaseLock.Lease> {
    Optional<L> tryAcquire(String key, Duration ttl);

    interface Lease extends AutoCloseable {
        boolean renew();
        void release();
        @Override
        void close();
    }
}
