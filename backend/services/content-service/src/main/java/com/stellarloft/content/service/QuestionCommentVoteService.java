package com.stellarloft.content.service;

import com.stellarloft.content.vo.QuestionCommentVoteResponse;

/**
 * 问题评论投票服务（赞同 / 反对、可切换、可取消）。评论投票不进声望账本、不写配额、不走频控。
 */
public interface QuestionCommentVoteService {

    /** 赞同问题评论（反对 → 赞同原子切换；重复赞同幂等 no-op；仅行状态变为赞同时发事件） */
    QuestionCommentVoteResponse upvote(Long commentId, Long userId);

    /** 取消赞同（没有赞同票或当前为反对票时幂等 no-op） */
    QuestionCommentVoteResponse cancelUpvote(Long commentId, Long userId);

    /** 反对问题评论（赞同 → 反对原子切换；重复反对幂等 no-op；不发通知、不动声望） */
    QuestionCommentVoteResponse downvote(Long commentId, Long userId);

    /** 取消反对（没有反对票或当前为赞同票时幂等 no-op） */
    QuestionCommentVoteResponse cancelDownvote(Long commentId, Long userId);
}