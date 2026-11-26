package com.stellarloft.content.support.view;

import java.time.Duration;

/**
 * 浏览去重：同一自然日内同一访问者对同一内容只计一次。
 *
 * <p>实现必须是<b>原子</b>的（「判断 + 占位」一步完成），否则并发首访会双计数：
 * Redis 用 {@code SET NX}，内存用 {@code ConcurrentHashMap.compute}。
 */
public interface ViewDeduper {

    /**
     * 尝试占位。
     *
     * @return {@code true} 表示本次是当天首次浏览（应计数）；{@code false} 表示当天已浏览过
     */
    boolean markFirstView(String key, Duration ttl);
}
