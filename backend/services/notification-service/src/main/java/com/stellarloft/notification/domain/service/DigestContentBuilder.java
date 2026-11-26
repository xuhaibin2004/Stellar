package com.stellarloft.notification.domain.service;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 摘要通知文案：
 * DAILY  → 你有 8 条未读通知：评论与回复 5 · 点赞与收藏 2 · 关注 1
 * WEEKLY → 最近 7 天你有 8 条未读通知：…
 * 最多列 4 组，其余「等 N 类」；总长度远小于 255，不需要截断（仍会走 snapshot 兜底）。
 */
public final class DigestContentBuilder {

    private static final int MAX_LABELS = 4;

    private DigestContentBuilder() {
    }

    public static String build(DigestFrequency frequency, List<DigestGroup> groups, int notificationCount) {
        String prefix = frequency == DigestFrequency.WEEKLY ? "最近 7 天你有 " : "你有 ";
        if (groups == null || groups.isEmpty()) {
            return prefix + notificationCount + " 条未读通知";
        }
        String body = groups.stream()
                .limit(MAX_LABELS)
                .map(group -> group.groupKey().label() + " " + group.itemCount())
                .collect(Collectors.joining(" · "));
        int rest = Math.max(0, groups.size() - MAX_LABELS);
        if (rest > 0) {
            body += " · 等 " + rest + " 类";
        }
        return prefix + notificationCount + " 条未读通知：" + body;
    }
}