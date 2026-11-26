package com.stellarloft.common.outbox;

/**
 * 单条 Outbox 投递处理器；抛 {@link OutboxDispatchException} 控制重试策略。
 */
@FunctionalInterface
public interface OutboxHandler {

    void dispatch(OutboxMessage message) throws Exception;
}
