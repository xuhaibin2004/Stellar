package com.stellarloft.common.outbox;

/**
 * Outbox 投递失败。retryable=false 时直接落 FAILED/SKIPPED，不再重试。
 */
public class OutboxDispatchException extends RuntimeException {

    private final boolean retryable;
    private final boolean skippable;

    public OutboxDispatchException(boolean retryable, boolean skippable, String message) {
        super(message);
        this.retryable = retryable;
        this.skippable = skippable;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public boolean isSkippable() {
        return skippable;
    }

    public static OutboxDispatchException retryable(String message) {
        return new OutboxDispatchException(true, false, message);
    }

    public static OutboxDispatchException permanent(String message) {
        return new OutboxDispatchException(false, false, message);
    }

    public static OutboxDispatchException skip(String message) {
        return new OutboxDispatchException(false, true, message);
    }
}
