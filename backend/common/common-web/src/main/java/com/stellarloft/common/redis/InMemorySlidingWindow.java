package com.stellarloft.common.redis;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 进程内滑动窗口：原子「检查 + 占位」，并周期性清扫长期不再访问的 key。
 *
 * <p>限流 key 通常包含 IP / 用户 ID 等高基数字段，只做惰性清理会让
 * {@code ConcurrentHashMap} 随历史访问量无限增长。本实现每分钟最多做一次
 * 全局清扫，把「窗口内已无时间戳」的 key 移除；清扫按窗口大小判断，
 * 不会误删仍在窗口内的计数。
 */
public class InMemorySlidingWindow {

    private static final long SWEEP_INTERVAL_MILLIS = 60_000L;

    private final Clock clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final AtomicLong lastSweepAt = new AtomicLong(0L);

    public InMemorySlidingWindow() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemorySlidingWindow(Clock clock) {
        this.clock = clock;
    }

    /** 单条限流规则定义 */
    public record LimitRule(String key, int limit, Duration window) {
        public LimitRule {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("限流 key 不能为空");
            }
            Objects.requireNonNull(window, "限流窗口不能为 null");
        }
    }

    /**
     * 原子地「检查 + 记录」：窗口内已放行次数 &gt;= limit 时返回 false 且不记录。
     */
    public boolean tryAcquire(String key, int limit, Duration window) {
        if (limit <= 0) {
            return false;
        }
        long now = clock.millis();
        long windowMillis = Math.max(1L, window.toMillis());
        Window state = window(key, now);
        synchronized (state) {
            state.windowMillis = Math.max(state.windowMillis, windowMillis);
            evict(state, windowMillis, now);
            if (state.timestamps.size() >= limit) {
                return false;
            }
            state.timestamps.addLast(now);
        }
        maybeSweep(now);
        return true;
    }

    /**
     * 多维度联合原子「检查 + 占位」：全部维度均未达上限时同时写入。
     */
    public boolean tryAcquireAll(List<LimitRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        for (LimitRule rule : rules) {
            if (rule.limit() <= 0) {
                return false;
            }
        }
        long now = clock.millis();
        List<String> sortedKeys = rules.stream().map(LimitRule::key).distinct().sorted().toList();
        Map<String, Window> locked = new HashMap<>(sortedKeys.size());
        boolean acquired = acquireSorted(rules, sortedKeys, 0, now, locked);
        if (acquired) {
            maybeSweep(now);
        }
        return acquired;
    }

    /** 窗口内已记录次数（不记录本次） */
    public long count(String key, Duration window) {
        long now = clock.millis();
        Window state = window(key, now);
        long windowMillis = Math.max(1L, window.toMillis());
        synchronized (state) {
            evict(state, windowMillis, now);
            return state.timestamps.size();
        }
    }

    /** 记录一次命中（用于「先校验、失败才计数」的场景） */
    public void record(String key, Duration window) {
        long now = clock.millis();
        long windowMillis = Math.max(1L, window.toMillis());
        Window state = window(key, now);
        synchronized (state) {
            state.windowMillis = Math.max(state.windowMillis, windowMillis);
            evict(state, windowMillis, now);
            state.timestamps.addLast(now);
        }
        maybeSweep(now);
    }

    /** 清空计数（不存在时幂等） */
    public void clear(String key) {
        if (key != null) {
            windows.remove(key);
        }
    }

    /** 仅供单测断言清扫效果 */
    int size() {
        return windows.size();
    }

    private boolean acquireSorted(List<LimitRule> rules, List<String> sortedKeys, int idx,
                                  long now, Map<String, Window> locked) {
        if (idx == sortedKeys.size()) {
            for (LimitRule rule : rules) {
                Window state = locked.get(rule.key());
                long windowMillis = Math.max(1L, rule.window().toMillis());
                state.windowMillis = Math.max(state.windowMillis, windowMillis);
                evict(state, windowMillis, now);
                if (rule.limit() <= 0 || state.timestamps.size() >= rule.limit()) {
                    return false;
                }
            }
            for (LimitRule rule : rules) {
                locked.get(rule.key()).timestamps.addLast(now);
            }
            return true;
        }
        String key = sortedKeys.get(idx);
        Window state = window(key, now);
        synchronized (state) {
            locked.put(key, state);
            return acquireSorted(rules, sortedKeys, idx + 1, now, locked);
        }
    }

    private void maybeSweep(long now) {
        long last = lastSweepAt.get();
        if (now - last < SWEEP_INTERVAL_MILLIS || !lastSweepAt.compareAndSet(last, now)) {
            return;
        }
        windows.forEach((key, state) -> windows.computeIfPresent(key, (k, current) -> {
            synchronized (current) {
                long windowMillis = Math.max(1L, current.windowMillis);
                evict(current, windowMillis, now);
                if (current.timestamps.isEmpty()
                        && now - current.lastAccessAt >= windowMillis) {
                    return null;
                }
                return current;
            }
        }));
    }

    private static void evict(Window state, long windowMillis, long now) {
        Deque<Long> timestamps = state.timestamps;
        while (!timestamps.isEmpty() && now - timestamps.peekFirst() >= windowMillis) {
            timestamps.pollFirst();
        }
    }

    private Window window(String key, long now) {
        return windows.compute(key, (k, current) -> {
            Window state = current == null ? new Window() : current;
            state.lastAccessAt = now;
            return state;
        });
    }

    private static final class Window {
        private final Deque<Long> timestamps = new ArrayDeque<>();
        private volatile long windowMillis = 1L;
        private volatile long lastAccessAt;
    }
}
