package com.stellarloft.content.support.view;

import java.time.Duration;
import java.time.LocalDate;

/**
 * 浏览计数用到的 Redis 键约定，集中一处避免「写的时候一套、刷的时候另一套」。
 *
 * <p>键空间划分：
 * <ul>
 *   <li>{@code view:post:{postId}:{date}:{viewerKey}} —— 去重标记（SET NX，24h 过期）</li>
 *   <li>{@code view:count:post:{postId}} —— 待回刷的浏览增量（INCR）</li>
 *   <li>{@code view:dirty:post} —— 有增量待回刷的 id 集合（SADD，回刷后 SREM）</li>
 *   <li>{@code view:rows:post} —— 待落库的按日浏览行（SADD，回刷后 SREM）</li>
 * </ul>
 */
public final class ViewKeys {

    /** 去重标记的存活时间：24 小时足够覆盖「跨零点仍在看同一篇」的边界情况 */
    public static final Duration DEDUPE_TTL = Duration.ofHours(24);

    /** 待回刷计数器与脏集合的兜底存活时间：7 天防止持久化残留 */
    public static final Duration COUNT_TTL = Duration.ofDays(7);

    /** 单批回刷租约：超过该时间后允许其他实例接管同一 receipt */
    public static final Duration VIEW_LEASE = Duration.ofMinutes(5);

    /** 按日浏览行缓冲的兜底存活时间：2 天覆盖跨零点回刷与短暂故障 */
    public static final Duration ROW_BUFFER_TTL = Duration.ofDays(2);

    /** 待回刷的帖子 id 集合 */
    public static final String DIRTY_POSTS = "view:dirty:post";

    /** 待回刷的问题 id 集合 */
    public static final String DIRTY_QUESTIONS = "view:dirty:question";

    /** 待落库的帖子按日浏览行 */
    public static final String POST_ROWS = "view:rows:post";

    /** 待落库的问题按日浏览行 */
    public static final String QUESTION_ROWS = "view:rows:question";

    private ViewKeys() {
    }

    public static String postDedupeKey(long postId, String viewerKey, LocalDate date) {
        return "view:post:" + postId + ":" + date + ":" + viewerKey;
    }

    public static String questionDedupeKey(long questionId, String viewerKey, LocalDate date) {
        return "view:question:" + questionId + ":" + date + ":" + viewerKey;
    }

    public static String postCountKey(long postId) {
        return "view:count:post:" + postId;
    }

    public static String questionCountKey(long questionId) {
        return "view:count:question:" + questionId;
    }

    public static String postReceiptKey(long postId) {
        return "view:receipt:post:" + postId;
    }

    public static String questionReceiptKey(long questionId) {
        return "view:receipt:question:" + questionId;
    }

    public static String postLeaseKey(long postId) {
        return "view:lease:post:" + postId;
    }

    public static String questionLeaseKey(long questionId) {
        return "view:lease:question:" + questionId;
    }

    public static String rowMember(LocalDate date, long contentId, String viewerKey) {
        return date + "|" + contentId + "|" + viewerKey;
    }

    /**
     * 解析 {@link #rowMember} 生成的成员；非法成员返回 {@code null}，由调用方清理。
     */
    public static ViewDailyRow parseRowMember(String member) {
        if (member == null) {
            return null;
        }
        int first = member.indexOf('|');
        int second = first < 0 ? -1 : member.indexOf('|', first + 1);
        if (first <= 0 || second <= first + 1 || second == member.length() - 1) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(member.substring(0, first));
            long contentId = Long.parseLong(member.substring(first + 1, second));
            String viewerKey = member.substring(second + 1);
            return new ViewDailyRow(date, contentId, viewerKey);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
