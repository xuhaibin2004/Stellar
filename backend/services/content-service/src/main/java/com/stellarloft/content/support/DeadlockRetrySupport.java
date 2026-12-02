package com.stellarloft.content.support;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
public final class DeadlockRetrySupport {

    private static final int MAX_ATTEMPTS = 3;

    private DeadlockRetrySupport() {
    }

    public static <T> T execute(TransactionTemplate transaction, TransactionCallback<T> action) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.execute(action);
            } catch (DeadlockLoserDataAccessException | CannotAcquireLockException e) {
                if (attempt == MAX_ATTEMPTS) {
                    throw e;
                }
                log.warn("Retrying vote transaction after lock conflict: attempt={}", attempt);
            }
        }
    }
}
