package com.stellarloft.common.metrics;

import com.stellarloft.identity.api.BlockDirection;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Metrics;

/**
 * 全局屏蔽写操作与拦截点指标；标签值全部使用有限枚举，禁止写入 userId 等高基数数据。
 */
public final class BlockMetrics {

    private static final String OPERATIONS = "stellar.block.operations";
    private static final String INTERCEPTED = "stellar.block.intercepted";

    private BlockMetrics() {
    }

    public static void recordOperation(String action, String result) {
        counter(OPERATIONS, "action", action, "result", result).increment();
    }

    public static void recordIntercepted(String service, String scene, BlockDirection direction) {
        if (direction == null || direction == BlockDirection.NONE) {
            return;
        }
        counter(INTERCEPTED, "service", service, "scene", scene,
                "direction", directionOf(direction)).increment();
    }

    public static void recordIntercepted(String service, String scene,
                                         boolean targetBlockedActor, boolean actorBlockedTarget) {
        if (!targetBlockedActor && !actorBlockedTarget) {
            return;
        }
        String direction = targetBlockedActor && actorBlockedTarget ? "mutual"
                : targetBlockedActor ? "by_target" : "by_actor";
        counter(INTERCEPTED, "service", service, "scene", scene, "direction", direction).increment();
    }

    private static String directionOf(BlockDirection direction) {
        return switch (direction) {
            case BLOCKED_BY_TARGET -> "by_target";
            case BLOCKED_BY_ACTOR -> "by_actor";
            case MUTUAL -> "mutual";
            case NONE -> throw new IllegalArgumentException("NONE 不应进入指标标签");
        };
    }

    private static Counter counter(String name, String... tags) {
        return Metrics.counter(name, tags);
    }
}
