package com.stellarloft.content.domain.vo;

/**
 * 投票计数快照。
 *
 * <p>得分在 Java 侧算、不落库：{@code t_answer} 只存 {@code upvote_count} /
 * {@code downvote_count} 两个独立列，{@code score} 是派生值。存三列会互相漂移，
 * 且计数由原子 SQL（{@code GREATEST(..., 0)} 钳制）维护，Java 侧累加一定会丢更新。
 */
public record VoteTally(int upvoteCount, int downvoteCount) {

    public static final VoteTally ZERO = new VoteTally(0, 0);

    /** 得分 = 赞同 − 反对；负数合法 */
    public int score() {
        return upvoteCount - downvoteCount;
    }
}
