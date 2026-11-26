package com.stellarloft.content.service.answer.command;

/**
 * 回答评论投票指令。
 *
 * <p>与 {@link AnswerVoteCmd} 同构，复用同一套 {@link VoteAction}：评论投票的四个动作
 * 与回答投票逐条相同，差异只在「不记声望」与「事件载荷带 answerId」——那两件事
 * 属于 Exe，不是动作本身。
 *
 * @param commentId 被投票的回答评论
 * @param userId    投票人
 * @param action    动作
 */
public record AnswerCommentVoteCmd(Long commentId, Long userId, VoteAction action) {

    public static AnswerCommentVoteCmd upvote(Long commentId, Long userId) {
        return new AnswerCommentVoteCmd(commentId, userId, VoteAction.UPVOTE);
    }

    public static AnswerCommentVoteCmd cancelUpvote(Long commentId, Long userId) {
        return new AnswerCommentVoteCmd(commentId, userId, VoteAction.CANCEL_UPVOTE);
    }

    public static AnswerCommentVoteCmd downvote(Long commentId, Long userId) {
        return new AnswerCommentVoteCmd(commentId, userId, VoteAction.DOWNVOTE);
    }

    public static AnswerCommentVoteCmd cancelDownvote(Long commentId, Long userId) {
        return new AnswerCommentVoteCmd(commentId, userId, VoteAction.CANCEL_DOWNVOTE);
    }
}
