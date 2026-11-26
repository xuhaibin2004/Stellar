package com.stellarloft.content.service.answer.command;

/**
 * 回答投票指令。
 *
 * <p>四个 HTTP 端点共用同一个执行入口——它们的差异只有「作用在哪个方向」和
 * 「是投票还是撤票」两件事，全部由 {@link VoteAction} 承载。拆成四个 Exe 会得到
 * 四份逐字相同的校验链（账号 → 可见性 → 自投）与结算逻辑，正是改造前
 * ServiceImpl 的问题缩影。
 *
 * @param answerId 被投票的回答
 * @param userId   投票人
 * @param action   动作
 */
public record AnswerVoteCmd(Long answerId, Long userId, VoteAction action) {

    public static AnswerVoteCmd upvote(Long answerId, Long userId) {
        return new AnswerVoteCmd(answerId, userId, VoteAction.UPVOTE);
    }

    public static AnswerVoteCmd cancelUpvote(Long answerId, Long userId) {
        return new AnswerVoteCmd(answerId, userId, VoteAction.CANCEL_UPVOTE);
    }

    public static AnswerVoteCmd downvote(Long answerId, Long userId) {
        return new AnswerVoteCmd(answerId, userId, VoteAction.DOWNVOTE);
    }

    public static AnswerVoteCmd cancelDownvote(Long answerId, Long userId) {
        return new AnswerVoteCmd(answerId, userId, VoteAction.CANCEL_DOWNVOTE);
    }
}
